package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.StoredField
import org.apache.lucene.document.StringField
import org.apache.lucene.index.Term as LTerm
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * `SoftDeletesRetentionMergePolicy` keeps the same soft-deleted documents through merges, and the writer drops
 * the same fully deleted segments, as Lucene 10.6.
 */
class LuceneSoftDeletesRetentionParityTest {
    private fun lDoc(id: Int, keep: Boolean) = Document().apply {
        add(StringField("id", "$id", Field.Store.NO)); add(StoredField("id", "$id")); if (keep) add(StringField("keep", "yes", Field.Store.NO))
    }

    private fun kDoc(id: Int, keep: Boolean) = Lucene10Document(listOfNotNull(
        IndexableField.Indexed.keyword("id", "$id"), IndexableField.Stored("id", StoredValue.Text("$id")),
        if (keep) IndexableField.Indexed.keyword("keep", "yes") else null,
    ))

    /** Per segment: (maxDoc, ids of documents not hard-deleted, in order). */
    private fun shape(dir: org.apache.lucene.store.Directory) = org.apache.lucene.index.DirectoryReader.open(dir).use { r ->
        r.leaves().map { leaf ->
            val reader = leaf.reader()
            reader.maxDoc() to (0 until reader.maxDoc()).filter { reader.liveDocs?.get(it) != false }.map { reader.storedFields().document(it).get("id") }
        }
    }

    private fun copy(k: ByteArrayDirectory) = ByteBuffersDirectory().also { l ->
        for (name in k.listAll()) {
            if (name == "write.lock") continue
            val bytes = k.openInput(name).use { ByteArray(it.length.toInt()).also { b -> it.readBytes(b, 0, b.size) } }
            l.createOutput(name, org.apache.lucene.store.IOContext.DEFAULT).use { it.writeBytes(bytes, bytes.size) }
        }
    }

    @Test
    fun retainedSoftDeletesSurviveMergesLikeLucene() {
        val random = Random(91)
        repeat(8) { round ->
            val l = ByteBuffersDirectory()
            val k = ByteArrayDirectory()
            val lw = org.apache.lucene.index.IndexWriter(l, org.apache.lucene.index.IndexWriterConfig()
                .setSoftDeletesField("soft").setMaxBufferedDocs(5)
                .setMergePolicy(org.apache.lucene.index.SoftDeletesRetentionMergePolicy("soft",
                    { org.apache.lucene.search.TermQuery(LTerm("keep", "yes")) }, org.apache.lucene.index.NoMergePolicy.INSTANCE)))
            val kw = IndexWriter(k, IndexWriterConfig()
                .setSoftDeletesField("soft").setMaxBufferedDocs(5)
                .setMergePolicy(SoftDeletesRetentionMergePolicy("soft", { com.oddlyclever.kucene.TermQuery("keep", "yes") }, NoMergePolicy.INSTANCE)))
            val keep = BooleanArray(20) { random.nextInt(3) == 0 }
            for (i in 0 until 20) { lw.addDocument(lDoc(i, keep[i])); kw.addDocument(kDoc(i, keep[i])) }
            lw.commit(); kw.commit()
            // Soft-update some documents (the old copy is soft-deleted), and soft-delete a whole first segment.
            val targets = (0 until 20).filter { random.nextInt(2) == 0 || (round % 2 == 0 && it < 5) }
            for (i in targets) {
                lw.softUpdateDocument(LTerm("id", "$i"), lDoc(100 + i, false), NumericDocValuesField("soft", 1L))
                kw.softUpdateDocument(Term("id", "$i"), kDoc(100 + i, false), IndexableField.DocValue.numeric("soft", 1L))
            }
            lw.commit(); kw.commit()
            assertEquals(shape(l), shape(copy(k)), "round $round after soft updates")
            lw.forceMerge(1); kw.forceMerge(1)
            lw.commit(); kw.commit()
            assertEquals(shape(l), shape(copy(k)), "round $round after force merge")
            lw.close(); kw.close()
        }
    }
}
