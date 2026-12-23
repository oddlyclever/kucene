package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.Lucene94FieldInfosFormat
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.FieldType
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexOptions as LuceneIndexOptions
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.PostingsEnum
import org.apache.lucene.search.DocIdSetIterator
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LucenePostingsReadCompatibilityTest {
    private val words = listOf("alpha", "beta", "gamma", "delta", "socket", "timeout", "retry", "handshake", "Zürich", "node") +
        (0 until 300).map { "w$it" }

    private fun buildIndex(): ByteBuffersDirectory {
        val random = Random(4)
        val dir = ByteBuffersDirectory()
        val offsets = FieldType(TextField.TYPE_NOT_STORED).apply { setIndexOptions(LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS); freeze() }
        val freqsOnly = FieldType(TextField.TYPE_NOT_STORED).apply { setIndexOptions(LuceneIndexOptions.DOCS_AND_FREQS); freeze() }
        IndexWriter(dir, IndexWriterConfig(StandardAnalyzer()).setUseCompoundFile(false)).use { w ->
            for (i in 0 until 12_000) {
                val text = (0 until 1 + random.nextInt(30)).joinToString(" ") {
                    if (random.nextInt(3) == 0) "common" else words[minOf(random.nextInt(words.size), random.nextInt(words.size), random.nextInt(words.size))]
                }
                w.addDocument(Document().apply {
                    add(StringField("id", "doc$i", Field.Store.NO))
                    add(TextField("body", text, Field.Store.NO))
                    if (i % 3 == 0) add(Field("off", text, offsets))
                    if (i % 2 == 0) add(Field("freq", text, freqsOnly))
                    add(StringField("bucket", "b${i % 7}", Field.Store.NO))
                })
            }
            w.forceMerge(1)
            w.commit()
        }
        return dir
    }

    @Test
    fun kuceneReadsEveryTermAndPostingOfLuceneIndex() {
        val lucene = buildIndex()
        val kucene = lucene.toKucene()
        val segment = SegmentInfos.readLatestCommit(kucene, siReader).segments.single().info
        val fieldInfos = Lucene94FieldInfosFormat.read(kucene, segment)
        val suffix = kucene.listAll().first { it.endsWith(".tmd") }.removePrefix("${segment.name}_").removeSuffix(".tmd")
        val hasProx = fieldInfos.any { it.indexOptions.hasPositions }
        val hasPayOff = fieldInfos.any { it.indexOptions.hasOffsets || it.storePayloads }
        val postings = Lucene104PostingsReader(kucene, segment, suffix, hasProx, hasPayOff)
        Lucene103BlockTreeTermsReader(kucene, segment, fieldInfos, suffix, postings).use { terms ->
            DirectoryReader.open(lucene).use { reader ->
                val leaf = reader.leaves().single().reader()
                for (fieldName in listOf("id", "body", "off", "freq", "bucket")) {
                    val kTerms = terms.terms(fieldName)!!
                    val lTerms = leaf.terms(fieldName)
                    assertEquals(lTerms.size(), kTerms.numTerms, "numTerms $fieldName")
                    assertEquals(lTerms.sumDocFreq, kTerms.sumDocFreq)
                    assertEquals(lTerms.docCount, kTerms.docCount)
                    val all = terms.allTerms(kTerms)
                    val te = lTerms.iterator()
                    var i = 0
                    var term: BytesRef? = te.next()
                    while (term != null) {
                        val k = all[i]
                        assertContentEquals(term.bytes.copyOfRange(term.offset, term.offset + term.length), k.term, "term #$i of $fieldName")
                        assertEquals(te.docFreq(), k.state.docFreq)
                        assertEquals(te.totalTermFreq(), k.state.totalTermFreq)
                        if (i % 7 == 0 || te.docFreq() > 200) {
                            val p = postings.postings(kTerms.field, k.state)
                            val pe = te.postings(null, PostingsEnum.ALL.toInt())
                            var d = 0
                            var posIdx = 0
                            while (pe.nextDoc() != DocIdSetIterator.NO_MORE_DOCS) {
                                assertEquals(pe.docID(), p.docs[d], "doc of term $i in $fieldName")
                                if (p.freqs != null) {
                                    assertEquals(pe.freq(), p.freqs[d])
                                    if (p.positions != null) repeat(pe.freq()) {
                                        assertEquals(pe.nextPosition(), p.positions[posIdx])
                                        if (p.startOffsets != null) {
                                            assertEquals(pe.startOffset(), p.startOffsets[posIdx])
                                            assertEquals(pe.endOffset(), p.endOffsets!![posIdx])
                                        }
                                        posIdx++
                                    }
                                }
                                d++
                            }
                            assertEquals(p.docs.size, d)
                        }
                        val seek = terms.seekExact(kTerms, k.term)
                        assertEquals(k.state.docFreq, seek?.state?.docFreq, "seekExact term #$i of $fieldName")
                        term = te.next()
                        i++
                    }
                    assertEquals(all.size, i)
                }
            }
        }
    }

    @Test
    fun kuceneRewritesTermsAndPostingsByteIdentically() {
        val lucene = buildIndex()
        val kucene = lucene.toKucene()
        val segment = SegmentInfos.readLatestCommit(kucene, siReader).segments.single().info
        val fieldInfos = Lucene94FieldInfosFormat.read(kucene, segment)
        val norms = com.oddlyclever.kucene.compat.lucene.Lucene90NormsFormat.read(kucene, segment)
        val suffix = kucene.listAll().first { it.endsWith(".tmd") }.removePrefix("${segment.name}_").removeSuffix(".tmd")
        val hasProx = fieldInfos.any { it.indexOptions.hasPositions }
        val hasPayloads = fieldInfos.any { it.storePayloads }
        val hasOffsets = fieldInfos.any { it.indexOptions.hasOffsets }
        val reader = Lucene103BlockTreeTermsReader(kucene, segment, fieldInfos, suffix, Lucene104PostingsReader(kucene, segment, suffix, hasProx, hasPayloads || hasOffsets))
        val target = com.oddlyclever.kucene.store.ByteArrayDirectory()
        val writer = Lucene103BlockTreeTermsWriter(target, segment, suffix, Lucene104PostingsWriter(target, segment, suffix, hasProx, hasPayloads, hasOffsets))
        reader.use {
            for (name in reader.fieldNames) {
                val terms = reader.terms(name)!!
                val fieldNorms = norms[terms.field.number]
                val entries = reader.allTerms(terms)
                writer.writeField(terms.field, entries.asSequence().map { it.term to reader.postings.postings(terms.field, it.state) }) { doc -> fieldNorms?.get(doc) }
            }
        }
        writer.close()
        for (ext in listOf("tmd", "tim", "tip", "psm", "doc", "pos", "pay")) {
            val file = "${segment.name}_$suffix.$ext"
            if (file !in kucene.listAll()) continue
            assertContentEquals(kucene.toByteArray(file), target.toByteArray(file), "byte-identical $file")
        }
    }
}
