package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.Term
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.TermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Indexes written by real older Lucene 10.x releases (fixtures generated once with those releases'
 * jars), read by Kucene and by Lucene 10.6 with its backward codecs; both must agree exactly.
 */
class OlderLuceneFixturesTest {
    private fun fixture(version: String): Pair<ByteArrayDirectory, ByteBuffersDirectory> {
        val kucene = ByteArrayDirectory()
        val lucene = ByteBuffersDirectory()
        ZipInputStream(javaClass.getResourceAsStream("/fixtures/lucene-$version.zip")!!).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val bytes = zip.readBytes()
                kucene.createOutput(entry.name).use { it.writeBytes(bytes) }
                lucene.createOutput(entry.name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
            }
        }
        return kucene to lucene
    }

    private fun assertMatchesLucene(version: String) {
        val (kucene, lucene) = fixture(version)
        Lucene10IndexReader.open(kucene).use { kReader ->
            DirectoryReader.open(lucene).use { lReader ->
                assertEquals(lReader.numDocs(), kReader.numDocs, "numDocs for $version")
                for (word in listOf("w0", "w3", "w17", "w64", "w119")) {
                    for (field in listOf("body", "off")) {
                        val l = IndexSearcher(lReader).search(TermQuery(Term(field, word)), 30)
                        val k = kReader.termQuery(field, word.encodeToByteArray(), 30)
                        assertEquals(l.scoreDocs.size, k.size, "$version $field:$word hits")
                        for (i in k.indices) {
                            assertEquals(l.scoreDocs[i].doc, k[i].doc, "$version $field:$word doc rank $i")
                            assertEquals(l.scoreDocs[i].score, k[i].score, "$version $field:$word score rank $i")
                        }
                    }
                }
                assertEquals("doc5", kReader.segments[0].document(5).single().value.let { (it as com.oddlyclever.kucene.compat.lucene.StoredValue.Text).value })
            }
        }
    }

    @Test
    fun readsLucene103Indexes() = assertMatchesLucene("10.3.2")

    @Test
    fun readsLucene101Indexes() = assertMatchesLucene("10.1.0")

    @Test
    fun readsLucene100Indexes() = assertMatchesLucene("10.0.0")

    @Test
    fun readsLucene912Indexes() = assertMatchesLucene("9.12.1")

    @Test
    fun readsLucene99Indexes() = assertMatchesLucene("9.11.1")

    @Test
    fun upgradesLucene912IndexLikeIndexUpgrader() {
        val (kucene, lucene) = fixture("9.12.1")
        val before = DirectoryReader.open(lucene).use { r ->
            val s = IndexSearcher(r)
            listOf("w0", "w3", "w17", "w64", "w119").flatMap { w -> listOf("body", "off").map { f -> s.search(TermQuery(Term(f, w)), 10_000).scoreDocs.map { r.storedFields().document(it.doc).get("id") }.toSet() } } to r.leaves().size
        }
        Lucene10IndexWriter(kucene).use { w ->
            w.upgrade()
            w.commit()
        }
        val upgraded = ByteBuffersDirectory()
        for (name in kucene.listAll()) {
            if (name == "write.lock") continue
            val bytes = kucene.openInput(name).use { i -> ByteArray(i.length.toInt()).also { i.readBytes(it, 0, it.size) } }
            upgraded.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        kotlin.test.assertTrue(org.apache.lucene.index.CheckIndex(upgraded).use { it.checkIndex() }.clean)
        DirectoryReader.open(upgraded).use { r ->
            // Lucene's IndexUpgrader, with its default TieredMergePolicy, merges several old segments into one.
            assertEquals(if (before.second > 1) 1 else before.second, r.leaves().size, "old segments merged into one")
            for (leaf in r.leaves()) assertEquals("Lucene104", (leaf.reader() as org.apache.lucene.index.SegmentReader).segmentInfo.info.codec.name)
            val s = IndexSearcher(r)
            val after = listOf("w0", "w3", "w17", "w64", "w119").flatMap { w -> listOf("body", "off").map { f -> s.search(TermQuery(Term(f, w)), 10_000).scoreDocs.map { r.storedFields().document(it.doc).get("id") }.toSet() } }
            // Rewriting drops deleted documents, which changes BM25 statistics (as Lucene's IndexUpgrader does), so compare matches, not scores.
            assertEquals(before.first, after, "same matching documents")
        }
    }
    @Test
    fun forceMergesEveryLucene10ReleaseIntoOneLucene106Segment() {
        for (version in listOf("9.11.1", "9.12.1", "10.0.0", "10.1.0", "10.3.2")) {
            val (kucene, lucene) = fixture(version)
            val before = DirectoryReader.open(lucene).use { r ->
                val s = IndexSearcher(r)
                listOf("w0", "w3", "w17", "w64", "w119").flatMap { w -> listOf("body", "off").map { f -> s.count(TermQuery(Term(f, w))) } } to r.numDocs()
            }
            Lucene10IndexWriter(kucene).use { w ->
                w.forceMerge(1)
                w.commit()
                assertEquals(1, w.segmentCount, "$version merged")
            }
            val merged = ByteBuffersDirectory()
            for (name in kucene.listAll()) {
                if (name == "write.lock") continue
                val bytes = kucene.openInput(name).use { i -> ByteArray(i.length.toInt()).also { i.readBytes(it, 0, it.size) } }
                merged.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
            }
            kotlin.test.assertTrue(org.apache.lucene.index.CheckIndex(merged).use { it.checkIndex() }.clean, "$version CheckIndex")
            DirectoryReader.open(merged).use { r ->
                val s = IndexSearcher(r)
                val after = listOf("w0", "w3", "w17", "w64", "w119").flatMap { w -> listOf("body", "off").map { f -> s.count(TermQuery(Term(f, w))) } }
                assertEquals(before.first, after, "$version hit counts")
                assertEquals(before.second, r.numDocs())
            }
        }
    }
}
