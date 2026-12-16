package com.oddlyclever.kucene.compat.lucene10.codecs

import com.oddlyclever.kucene.compat.lucene.Lucene94FieldInfosFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99SegmentInfoFormat
import com.oddlyclever.kucene.compat.lucene.SegmentInfoReader
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene10.Lucene103BlockTreeTermsReader
import com.oddlyclever.kucene.compat.lucene10.Lucene103BlockTreeTermsWriter
import com.oddlyclever.kucene.compat.lucene10.Lucene104PostingsReader
import com.oddlyclever.kucene.compat.lucene10.codecs.lucene103.blocktree.FieldReader
import com.oddlyclever.kucene.compat.lucene10.toKucene
import com.oddlyclever.kucene.store.automaton.Automata
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.codecs.lucene103.blocktree.Lucene103BlockTreeTermsWriter as ApacheBlockTreeWriter
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.automaton.Operations as ApacheOps
import org.apache.lucene.util.automaton.RegExp as ApacheRegExp
import kotlin.test.Test
import kotlin.test.assertEquals

class Lucene10CodecsGapParityTest {

    @Test
    fun blockTreeConstantsReaderFieldsSizeIntegrityAndIntersectMatchLucene1060() {
        assertEquals(ApacheBlockTreeWriter.DEFAULT_MIN_BLOCK_SIZE, Lucene103BlockTreeTermsWriter.DEFAULT_MIN_BLOCK_SIZE)
        assertEquals(ApacheBlockTreeWriter.DEFAULT_MAX_BLOCK_SIZE, Lucene103BlockTreeTermsWriter.DEFAULT_MAX_BLOCK_SIZE)

        val luceneDir = ByteBuffersDirectory()
        IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer()).setUseCompoundFile(false)).use { w ->
            w.addDocument(Document().apply {
                add(StringField("id", "d0", Field.Store.YES))
                add(TextField("body", "alpha apricot beta", Field.Store.NO))
            })
            w.addDocument(Document().apply {
                add(StringField("id", "d1", Field.Store.YES))
                add(TextField("body", "alpha almond gamma", Field.Store.NO))
            })
            w.commit()
        }

        val siReader = SegmentInfoReader { d, _, name, id -> Lucene99SegmentInfoFormat.read(d, name, id) }
        val kucene = luceneDir.toKucene()
        val si = SegmentInfos.readLatestCommit(kucene, siReader).segments.single().info
        val fis = Lucene94FieldInfosFormat.read(kucene, si)
        val suffix = kucene.listAll().first { it.endsWith(".tmd") }.removePrefix(si.name).removeSuffix(".tmd").trimStart('_')
        val hasProx = fis.any { it.indexOptions.hasPositions }
        val hasPayOff = fis.any { it.indexOptions.hasOffsets || it.storePayloads }
        val postings = Lucene104PostingsReader(kucene, si, suffix, hasProx, hasPayOff)

        Lucene103BlockTreeTermsReader(kucene, si, fis, suffix, postings).use { kReader ->
            postings.checkIntegrity()
            kReader.checkIntegrity()

            DirectoryReader.open(luceneDir).use { dr ->
                val leaf = dr.leaves().single().reader()
                val kFields = kReader.iterator().asSequence().toList().sorted()
                assertEquals(leaf.fieldInfos.size(), kReader.size())
                assertEquals(leaf.fieldInfos.map { it.name }.sorted(), kFields)

                val kBody = FieldReader(si.name, kReader.terms("body")!!, kReader)
                val kMatched = ArrayList<String>()
                val kEnum = kBody.intersect(
                    CompiledAutomaton(
                        Automata.makeStringUnion(listOf("almond".encodeToByteArray(), "apricot".encodeToByteArray())),
                    ),
                    null as String?,
                )
                while (true) {
                    val t = kEnum.next() ?: break
                    kMatched.add(t)
                }

                val lAuto = org.apache.lucene.util.automaton.CompiledAutomaton(
                    ApacheOps.determinize(ApacheRegExp("almond|apricot").toAutomaton(), ApacheOps.DEFAULT_DETERMINIZE_WORK_LIMIT),
                )
                val lMatched = ArrayList<String>()
                val lEnum = leaf.terms("body")!!.intersect(lAuto, null)
                while (true) {
                    val b = lEnum.next() ?: break
                    lMatched.add(b.utf8ToString())
                }
                assertEquals(lMatched, kMatched)
            }
        }
    }
}
