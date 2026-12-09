package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.MultiTerms
import org.apache.lucene.index.PostingsEnum
import org.apache.lucene.search.DocIdSetIterator
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.Directory
import org.apache.lucene.store.IOContext
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Lucene 9.9-10.2 segments with payloads merge into a Lucene 10.6 segment with every posting intact. */
class OlderPayloadMergeTest {
    private fun load(version: String): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        ZipInputStream(javaClass.getResourceAsStream("/fixtures/lucene-$version-payloads.zip")!!).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                dir.createOutput(entry.name).use { it.writeBytes(zip.readBytes()) }
            }
        }
        return dir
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

    /** Every posting of the payload field, keyed by term and document id, with positions, offsets and payloads. */
    private fun postings(dir: Directory): Map<String, Map<String, List<String>>> = DirectoryReader.open(dir).use { reader ->
        val out = HashMap<String, MutableMap<String, List<String>>>()
        val terms = MultiTerms.getTerms(reader, "pay")!!.iterator()
        while (true) {
            val term = terms.next() ?: break
            val byDoc = HashMap<String, List<String>>()
            for (leaf in reader.leaves()) {
                val te = leaf.reader().terms("pay")!!.iterator()
                if (!te.seekExact(term)) continue
                val pe = te.postings(null, PostingsEnum.ALL.toInt())
                val live = leaf.reader().liveDocs
                while (pe.nextDoc() != DocIdSetIterator.NO_MORE_DOCS) {
                    if (live != null && !live.get(pe.docID())) continue
                    val id = leaf.reader().storedFields().document(pe.docID()).get("id")
                    byDoc[id] = List(pe.freq()) {
                        val pos = pe.nextPosition()
                        val p = pe.payload
                        "$pos:${pe.startOffset()}-${pe.endOffset()}:${p?.let { b -> b.bytes.copyOfRange(b.offset, b.offset + b.length).joinToString(",") }}"
                    }
                }
            }
            out[term.utf8ToString()] = byDoc
        }
        out
    }

    @Test
    fun mergesPayloadSegmentsFromLucene99Through101() {
        for (version in listOf("9.11.1", "10.0.0", "10.1.0", "10.2.2")) {
            val dir = load(version)
            val before = postings(toLucene(dir))
            assertTrue(before.values.any { docs -> docs.values.any { ps -> ps.any { !it.endsWith(":null") } } }, "$version fixture has payloads")
            Lucene10IndexWriter(dir).use { w ->
                w.forceMerge(1)
                w.commit()
                assertEquals(1, w.segmentCount, "$version merged")
            }
            val merged = toLucene(dir)
            assertTrue(CheckIndex(merged).use { it.checkIndex() }.clean, "$version CheckIndex")
            assertEquals(before, postings(merged), "$version postings and payloads")
        }
    }
}
