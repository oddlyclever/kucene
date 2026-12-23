package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.IndexFormatTooOldException
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.DocIdSetIterator as KDocIdSetIterator
import com.oddlyclever.kucene.store.index.PostingsEnum as KPostingsEnum
import com.oddlyclever.kucene.store.index.StoredValue
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.DocValuesType
import org.apache.lucene.index.LeafReader
import org.apache.lucene.index.PointValues
import org.apache.lucene.index.PostingsEnum
import org.apache.lucene.search.DocIdSetIterator
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Lucene's own backward-compatibility indexes written by Lucene 8.x releases (`unsupported.8.*.zip`, copied from
 * Lucene 10.6's `lucene-backward-codecs` tests), opened by Lucene 10.6 with a minimum supported major version of 8
 * and by Kucene; every field infos entry, stored field, term, posting, doc value, point and term vector must agree.
 */
class Lucene8IndexParityTest {
    // Every Lucene 8.x backward-compatibility index Lucene 10.6 ships: plain, index-sorted, doc-values updates, empty
    // and many-terms indexes.
    private val fixtures = this::class.java.getResource("/lucene8")!!.let { java.io.File(it.toURI()) }
        .list()!!.filter { it.endsWith(".zip") }.map { it.removeSuffix(".zip") }.sorted()

    private fun fixture(name: String): Pair<ByteArrayDirectory, ByteBuffersDirectory> {
        val kucene = ByteArrayDirectory()
        val lucene = ByteBuffersDirectory()
        ZipInputStream(javaClass.getResourceAsStream("/lucene8/$name.zip")!!).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val bytes = zip.readBytes()
                kucene.createOutput(entry.name).use { it.writeBytes(bytes) }
                lucene.createOutput(entry.name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
            }
        }
        return kucene to lucene
    }

    @Test
    fun defaultOpenRefusesLucene8IndexesLikeLucene() {
        for (name in fixtures) {
            val (kucene, lucene) = fixture(name)
            assertFailsWith<org.apache.lucene.index.IndexFormatTooOldException>(name) { DirectoryReader.open(lucene) }
            assertFailsWith<IndexFormatTooOldException>(name) { Lucene10IndexReader.open(kucene) }
        }
    }

    @Test
    fun readsEveryLucene8IndexLikeLucene() {
        val failures = ArrayList<String>()
        for (name in fixtures) {
            val (kucene, lucene) = fixture(name)
            try {
                readOne(name, kucene, lucene)
            } catch (t: Throwable) {
                failures += "$name: ${t::class.simpleName}: ${t.message?.take(300)}"
            }
        }
        assertEquals(emptyList(), failures, failures.joinToString("\n"))
    }

    /** Lucene 2.x to 7.x indexes: Lucene 10.6 refuses every one, even with the lowest minimum version it allows. */
    @Test
    fun refusesAncientIndexesLikeLucene() {
        val ancient = this::class.java.getResource("/lucene-ancient")!!.let { java.io.File(it.toURI()) }.list()!!.filter { it.endsWith(".zip") }.sorted()
        val failures = ArrayList<String>()
        for (file in ancient) {
            val kucene = ByteArrayDirectory()
            val lucene = ByteBuffersDirectory()
            ZipInputStream(javaClass.getResourceAsStream("/lucene-ancient/$file")!!).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val bytes = zip.readBytes()
                    kucene.createOutput(entry.name).use { it.writeBytes(bytes) }
                    lucene.createOutput(entry.name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
                }
            }
            val lErr = runCatching { DirectoryReader.open(lucene).close() }.exceptionOrNull()
            val lErr8 = runCatching { DirectoryReader.open(DirectoryReader.listCommits(lucene).last(), 8, null).close() }.exceptionOrNull()
            val kErr = runCatching { Lucene10IndexReader.open(kucene).close() }.exceptionOrNull()
            val kErr8 = runCatching { Lucene10IndexReader.open(kucene, 8).close() }.exceptionOrNull()
            if ((lErr is org.apache.lucene.index.IndexFormatTooOldException) != (kErr is IndexFormatTooOldException)) failures += "$file default: Lucene $lErr, Kucene $kErr"
            if ((lErr8 is org.apache.lucene.index.IndexFormatTooOldException) != (kErr8 is IndexFormatTooOldException)) failures += "$file min 8: Lucene $lErr8, Kucene $kErr8"
            if (lErr == null || lErr8 == null) failures += "$file: Lucene opened it"
        }
        assertEquals(emptyList(), failures, failures.joinToString("\n"))
    }

    private fun readOne(name: String, kucene: ByteArrayDirectory, lucene: ByteBuffersDirectory) {
        run {
            DirectoryReader.open(DirectoryReader.listCommits(lucene).last(), 8, null).use { lReader ->
                Lucene10IndexReader.open(kucene, 8).use { kIndex ->
                    val kReader = kIndex.asStoreReader()
                    assertEquals(lReader.leaves().size, kReader.leaves().size, "$name leaves")
                    assertEquals(lReader.maxDoc(), kReader.maxDoc, "$name maxDoc")
                    assertEquals(lReader.numDocs(), kReader.numDocs, "$name numDocs")
                    for ((i, lCtx) in lReader.leaves().withIndex()) {
                        compareLeaf("$name leaf $i", lCtx.reader(), kReader.leaves()[i].reader as Lucene10LeafReader, kIndex.segments[i])
                    }
                }
            }
        }
    }

    private fun compareLeaf(where: String, l: LeafReader, k: Lucene10LeafReader, seg: Lucene10SegmentReader) {
        assertEquals(l.maxDoc(), k.maxDoc, "$where maxDoc")
        val lLive = l.liveDocs
        for (doc in 0 until l.maxDoc()) {
            assertEquals(lLive?.get(doc) ?: true, k.liveDocs?.get(doc) ?: true, "$where live $doc")
        }
        val fieldInfos = l.fieldInfos
        assertEquals(fieldInfos.map { it.name }.toSet(), seg.fieldInfos.map { it.name }.toSet(), "$where field names")
        for (fi in fieldInfos) {
            val kfi = seg.fieldInfos.first { it.name == fi.name }
            val f = "$where ${fi.name}"
            assertEquals(fi.number, kfi.number, "$f number")
            assertEquals(fi.indexOptions.name, luceneName(kfi.indexOptions.name), "$f indexOptions")
            assertEquals(fi.docValuesType.name, luceneName(kfi.docValuesType.name), "$f docValuesType")
            assertEquals(fi.hasTermVectors(), kfi.storeTermVectors, "$f termVectors")
            assertEquals(fi.omitsNorms(), kfi.omitNorms, "$f omitNorms")
            assertEquals(fi.hasPayloads(), kfi.storePayloads, "$f payloads")
            assertEquals(fi.pointDimensionCount, kfi.pointDimensionCount, "$f pointDims")
            assertEquals(fi.pointIndexDimensionCount, kfi.pointIndexDimensionCount, "$f pointIndexDims")
            assertEquals(fi.pointNumBytes, kfi.pointNumBytes, "$f pointNumBytes")
            assertEquals(fi.attributes(), kfi.attributes, "$f attributes")
            if (fi.indexOptions != org.apache.lucene.index.IndexOptions.NONE) compareTerms(f, l, k, fi.name)
            if (fi.hasNorms()) compareNorms(f, l, k, fi.name)
            if (fi.docValuesType != DocValuesType.NONE) compareDocValues(f, l, k, fi.name, fi.docValuesType)
            if (fi.pointDimensionCount > 0) comparePoints(f, l, k, fi.name)
        }
        val lStored = l.storedFields()
        val kStored = k.storedFields()
        val lVectors = l.termVectors()
        for (doc in 0 until l.maxDoc()) {
            val ld = lStored.document(doc).fields.map { it.name() to render(it) }
            val kd = kStored.document(doc).fields.map { it.name to render(it.value) }
            assertEquals(ld, kd, "$where stored doc $doc")
            val lv = lVectors.get(doc)
            val kv = seg.termVectors(doc)
            if (lv == null) {
                assertEquals(null, kv?.takeIf { it.isNotEmpty() }, "$where vectors doc $doc")
            } else {
                val lFields = lv.toList()
                assertEquals(lFields.toSet(), kv.orEmpty().map { v -> seg.fieldInfos.first { it.number == v.fieldNumber }.name }.toSet(), "$where vector fields doc $doc")
                for (field in lFields) {
                    val kfv = kv!!.first { v -> seg.fieldInfos.first { it.number == v.fieldNumber }.name == field }
                    val te = lv.terms(field).iterator()
                    val lTerms = ArrayList<String>()
                    while (true) {
                        val t = te.next() ?: break
                        val pe = te.postings(null, PostingsEnum.ALL.toInt())
                        pe.nextDoc()
                        val positions = (0 until pe.freq()).map { "${pe.nextPosition()}:${pe.startOffset()}-${pe.endOffset()}:${pe.payload?.utf8ToString()}" }
                        lTerms += "${t.utf8ToString()}x${te.totalTermFreq()}$positions"
                    }
                    val kTerms = kfv.terms.map { e ->
                        val positions = (0 until e.freq).map { p ->
                            "${e.positions?.get(p) ?: -1}:${e.startOffsets?.get(p) ?: -1}-${e.endOffsets?.get(p) ?: -1}:${e.payloads?.get(p)?.decodeToString()}"
                        }
                        "${e.term.decodeToString()}x${e.freq}$positions"
                    }
                    assertEquals(lTerms, kTerms, "$where vectors doc $doc field $field")
                }
            }
        }
    }

    private fun luceneName(kotlinName: String): String = kotlinName.replace(Regex("([a-z])([A-Z])"), "$1_$2").uppercase()

    private fun render(f: org.apache.lucene.index.IndexableField): String = when {
        f.numericValue() != null -> "${f.numericValue()::class.simpleName}:${f.numericValue()}"
        f.binaryValue() != null -> "bytes:" + f.binaryValue().let { it.bytes.copyOfRange(it.offset, it.offset + it.length).toHex() }
        else -> "text:" + f.stringValue()
    }

    private fun render(v: StoredValue): String = when (v) {
        is StoredValue.Text -> "text:${v.value}"
        is StoredValue.Binary -> "bytes:" + v.value.toHex()
        is StoredValue.IntVal -> "Int:${v.value}"
        is StoredValue.LongVal -> "Long:${v.value}"
        is StoredValue.FloatVal -> "Float:${v.value}"
        is StoredValue.DoubleVal -> "Double:${v.value}"
    }

    private fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    private fun compareTerms(f: String, l: LeafReader, k: Lucene10LeafReader, field: String) {
        val lTerms = l.terms(field) ?: return assertEquals(null, k.terms(field), "$f terms")
        val kTerms = k.terms(field)!!
        assertEquals(lTerms.size(), kTerms.size(), "$f numTerms")
        assertEquals(lTerms.docCount, kTerms.docCount(), "$f docCount")
        assertEquals(lTerms.sumTotalTermFreq, kTerms.sumTotalTermFreq(), "$f sumTotalTermFreq")
        assertEquals(lTerms.sumDocFreq, kTerms.sumDocFreq(), "$f sumDocFreq")
        val lte = lTerms.iterator()
        val kte = kTerms.iterator()
        var n = 0
        while (true) {
            val lt = lte.next()
            val kt = kte.next()
            if (lt == null) {
                assertEquals(null, kt, "$f extra term after $n")
                break
            }
            val lBytes = lt.bytes.copyOfRange(lt.offset, lt.offset + lt.length)
            kotlin.test.assertContentEquals(lBytes, kte.termBytes(), "$f term #$n")
            assertEquals(lte.docFreq(), kte.docFreq(), "$f docFreq #$n")
            assertEquals(lte.totalTermFreq(), kte.totalTermFreq(), "$f totalTermFreq #$n")
            val lpe = lte.postings(null, PostingsEnum.ALL.toInt())
            val kpe = kte.postings(KPostingsEnum.ALL)
            while (true) {
                val ld = lpe.nextDoc()
                val kd = kpe.nextDoc()
                assertEquals(ld, if (kd == KDocIdSetIterator.NO_MORE_DOCS) DocIdSetIterator.NO_MORE_DOCS else kd, "$f #$n doc")
                if (ld == DocIdSetIterator.NO_MORE_DOCS) break
                assertEquals(lpe.freq(), kpe.freq(), "$f #$n doc $ld freq")
                if (l.fieldInfos.fieldInfo(field).indexOptions >= org.apache.lucene.index.IndexOptions.DOCS_AND_FREQS_AND_POSITIONS) {
                    repeat(lpe.freq()) {
                        assertEquals(lpe.nextPosition(), kpe.nextPosition(), "$f #$n doc $ld position")
                        assertEquals(lpe.startOffset(), kpe.startOffset(), "$f #$n doc $ld startOffset")
                        assertEquals(lpe.endOffset(), kpe.endOffset(), "$f #$n doc $ld endOffset")
                        val lp = lpe.payload?.let { it.bytes.copyOfRange(it.offset, it.offset + it.length).toHex() }
                        val kp = kpe.payload()?.takeIf { it.isNotEmpty() }?.toHex()
                        assertEquals(lp?.takeIf { it.isNotEmpty() }, kp, "$f #$n doc $ld payload")
                    }
                }
            }
            n++
        }
    }

    private fun compareNorms(f: String, l: LeafReader, k: Lucene10LeafReader, field: String) {
        val ln = l.getNormValues(field)
        val kn = k.norms(field)
        for (doc in 0 until l.maxDoc()) {
            val lHas = ln != null && ln.advanceExact(doc)
            val kHas = kn != null && kn.advanceExact(doc)
            assertEquals(lHas, kHas, "$f norm present doc $doc")
            if (lHas) assertEquals(ln!!.longValue(), kn!!.longValue(), "$f norm doc $doc")
        }
    }

    private fun compareDocValues(f: String, l: LeafReader, k: Lucene10LeafReader, field: String, type: DocValuesType) {
        when (type) {
            DocValuesType.NUMERIC -> {
                val lv = l.getNumericDocValues(field)
                val kv = k.numericDocValues(field)!!
                for (doc in 0 until l.maxDoc()) {
                    val has = lv.advanceExact(doc)
                    assertEquals(has, kv.advanceExact(doc), "$f has doc $doc")
                    if (has) assertEquals(lv.longValue(), kv.longValue(), "$f doc $doc")
                }
            }
            DocValuesType.BINARY -> {
                val lv = l.getBinaryDocValues(field)
                val kv = k.binaryDocValues(field)!!
                for (doc in 0 until l.maxDoc()) {
                    val has = lv.advanceExact(doc)
                    assertEquals(has, kv.advanceExact(doc), "$f has doc $doc")
                    if (has) assertEquals(lv.binaryValue().let { it.bytes.copyOfRange(it.offset, it.offset + it.length).toHex() }, kv.binaryValue().toHex(), "$f doc $doc")
                }
            }
            DocValuesType.SORTED -> {
                val lv = l.getSortedDocValues(field)
                val kv = k.sortedDocValues(field)!!
                assertEquals(lv.valueCount, kv.getValueCount(), "$f valueCount")
                for (doc in 0 until l.maxDoc()) {
                    val has = lv.advanceExact(doc)
                    assertEquals(has, kv.advanceExact(doc), "$f has doc $doc")
                    if (has) {
                        assertEquals(lv.ordValue(), kv.ordValue(), "$f ord doc $doc")
                        assertEquals(lv.lookupOrd(lv.ordValue()).let { it.bytes.copyOfRange(it.offset, it.offset + it.length).toHex() }, kv.lookupOrd(kv.ordValue()).toHex(), "$f value doc $doc")
                    }
                }
            }
            DocValuesType.SORTED_NUMERIC -> {
                val lv = l.getSortedNumericDocValues(field)
                val kv = k.sortedNumericDocValues(field)!!
                for (doc in 0 until l.maxDoc()) {
                    val has = lv.advanceExact(doc)
                    assertEquals(has, kv.advanceExact(doc), "$f has doc $doc")
                    if (has) {
                        val lValues = List(lv.docValueCount()) { lv.nextValue() }
                        assertEquals(lValues, List(kv.docValueCount()) { kv.nextValue() }, "$f doc $doc")
                    }
                }
            }
            DocValuesType.SORTED_SET -> {
                val lv = l.getSortedSetDocValues(field)
                val kv = k.sortedSetDocValues(field)!!
                assertEquals(lv.valueCount, kv.getValueCount(), "$f valueCount")
                for (doc in 0 until l.maxDoc()) {
                    val has = lv.advanceExact(doc)
                    assertEquals(has, kv.advanceExact(doc), "$f has doc $doc")
                    if (has) {
                        val lOrds = List(lv.docValueCount()) { lv.nextOrd() }
                        assertEquals(lOrds, List(kv.docValueCount()) { kv.nextOrd() }, "$f ords doc $doc")
                        for (ord in lOrds) {
                            assertEquals(lv.lookupOrd(ord).let { it.bytes.copyOfRange(it.offset, it.offset + it.length).toHex() }, kv.lookupOrd(ord).toHex(), "$f ord $ord")
                        }
                    }
                }
            }
            else -> Unit
        }
    }

    private fun comparePoints(f: String, l: LeafReader, k: Lucene10LeafReader, field: String) {
        val lp = l.getPointValues(field) ?: return
        val lPoints = ArrayList<String>()
        lp.intersect(object : PointValues.IntersectVisitor {
            override fun visit(docID: Int) = error("unexpected")
            override fun visit(docID: Int, packedValue: ByteArray) {
                lPoints += "$docID:${packedValue.toHex()}"
            }
            override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray): PointValues.Relation = PointValues.Relation.CELL_CROSSES_QUERY
        })
        val kPoints = ArrayList<String>()
        k.visitPoints(field) { doc, packed -> kPoints += "$doc:${packed.toHex()}" }
        assertEquals(lPoints.sorted(), kPoints.sorted(), "$f points")
        val kp = k.pointValues(field)!!
        assertEquals(lp.size(), kp.size, "$f point count")
        assertEquals(lp.minPackedValue.toHex(), kp.minPackedValue.toHex(), "$f min")
        assertEquals(lp.maxPackedValue.toHex(), kp.maxPackedValue.toHex(), "$f max")
    }
}
