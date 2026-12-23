package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StoredField
import org.apache.lucene.document.StringField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.Term as LTerm
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** `deleteDocuments(Query...)` deletes the same documents as Lucene 10.6's, buffered and flushed alike. */
class LuceneDeleteByQueryParityTest {
    private val colors = listOf("red", "green", "blue", "gray", "grape")

    private fun liveIds(dir: org.apache.lucene.store.Directory): Set<String> = DirectoryReader.open(dir).use { r ->
        val out = HashSet<String>()
        for (leaf in r.leaves()) {
            val live = leaf.reader().liveDocs
            val stored = leaf.reader().storedFields()
            for (d in 0 until leaf.reader().maxDoc()) if (live == null || live.get(d)) out += stored.document(d).get("id")
        }
        out
    }

    @Test
    fun deletesTheSameDocumentsAsLucene() {
        val random = Random(77)
        repeat(20) { round ->
            val l = ByteBuffersDirectory()
            val k = ByteArrayDirectory()
            org.apache.lucene.index.IndexWriter(l, org.apache.lucene.index.IndexWriterConfig().setMaxBufferedDocs(7)).use { lw ->
                Lucene10IndexWriter(k, Lucene10IndexWriterConfig(maxBufferedDocs = 7)).use { kw ->
                    var id = 0
                    repeat(6) { step ->
                        repeat(random.nextInt(15)) {
                            val color = colors[random.nextInt(colors.size)]
                            val n = id++
                            lw.addDocument(Document().apply {
                                add(StringField("color", color, Field.Store.NO)); add(StringField("id", "$n", Field.Store.NO)); add(StoredField("id", "$n"))
                            })
                            kw.addDocument(Lucene10Document(listOf(
                                IndexableField.Indexed.keyword("color", color), IndexableField.Indexed.keyword("id", "$n"),
                                IndexableField.Stored("id", StoredValue.Text("$n")),
                            )))
                        }
                        when ((step + round) % 4) {
                            0 -> {
                                lw.deleteDocuments(org.apache.lucene.search.TermQuery(LTerm("color", "red")))
                                kw.deleteDocuments(TermQuery("color", "red"))
                            }
                            1 -> {
                                lw.deleteDocuments(org.apache.lucene.search.PrefixQuery(LTerm("color", "gr")))
                                kw.deleteDocuments(PrefixQuery("color", "gr"))
                            }
                            2 -> {
                                val lq = org.apache.lucene.search.BooleanQuery.Builder()
                                    .add(org.apache.lucene.search.TermQuery(LTerm("color", "blue")), org.apache.lucene.search.BooleanClause.Occur.SHOULD)
                                    .add(org.apache.lucene.search.TermQuery(LTerm("id", "3")), org.apache.lucene.search.BooleanClause.Occur.SHOULD).build()
                                lw.deleteDocuments(lq)
                                kw.deleteDocuments(BooleanQuery(listOf(BooleanClause(TermQuery("color", "blue"), Occur.Should), BooleanClause(TermQuery("id", "3"), Occur.Should))))
                            }
                            else -> if (round == 3 && step == 3) {
                                lw.deleteDocuments(org.apache.lucene.search.MatchAllDocsQuery())
                                kw.deleteDocuments(MatchAllDocsQuery)
                            }
                        }
                    }
                    lw.commit()
                    kw.commit()
                }
            }
            val kLucene = ByteBuffersDirectory()
            for (name in k.listAll()) {
                if (name == "write.lock") continue
                val bytes = k.openInput(name).use { ByteArray(it.length.toInt()).also { b -> it.readBytes(b, 0, b.size) } }
                kLucene.createOutput(name, org.apache.lucene.store.IOContext.DEFAULT).use { it.writeBytes(bytes, bytes.size) }
            }
            assertEquals(liveIds(l), liveIds(kLucene), "round $round")
        }
    }
}
