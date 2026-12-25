package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.IndexFormatTooOldException
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.compat.lucene9.Lucene9IndexReader
import com.oddlyclever.kucene.store.index.DocIdSetIterator as KDocIdSetIterator
import com.oddlyclever.kucene.store.index.LeafReader as KLeafReader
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
 * Lucene's own backward-compatibility indexes written by every Lucene 9.x and 10.0-10.5 release (copied from Lucene
 * 10.6's `lucene-backward-codecs` tests), opened by Lucene 10.6 and by Kucene; every field infos entry, stored field,
 * term, posting, doc value, point, vector and term vector must agree, and so must KNN search results.
 */
class Lucene9And10IndexParityTest {
    // Every backward-compatibility index Lucene 10.6 ships for 9.x and 10.0-10.5: plain, index-sorted, int7 HNSW,
    // doc-values updates, empty and many-terms indexes.
    private val fixtures = this::class.java.getResource("/lucene9x10x")!!.let { java.io.File(it.toURI()) }
        .list()!!.filter { it.endsWith(".zip") }.map { it.removeSuffix(".zip") }.sorted()

    private fun fixture(name: String): Pair<ByteArrayDirectory, ByteBuffersDirectory> {
        val kucene = ByteArrayDirectory()
        val lucene = ByteBuffersDirectory()
        ZipInputStream(javaClass.getResourceAsStream("/lucene9x10x/$name.zip")!!).use { zip ->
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
    fun readsEveryLucene9And10IndexLikeLucene() {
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

    /**
     * Force-merging every 9.x and 10.0-10.5 index into one Lucene 10.6 segment, with both writers' default merge policy
     * (`TieredMergePolicy`), gives the same index in Kucene as in Lucene, doc ids included, and Lucene opens Kucene's
     * result.
     */
    @Test
    fun mergesEveryLucene9And10IndexLikeLucene() {
        val failures = ArrayList<String>()
        for (name in fixtures) {
            val (kucene, lucene) = fixture(name)
            if (runCatching { DirectoryReader.open(lucene).close() }.isFailure) continue
            try {
                // Index-sorted 9.11+ indexes carry a parent field; Lucene's writer must be told about it, as its own
                // backward-compatibility test does.
                val parentField = DirectoryReader.open(lucene).use { r ->
                    r.leaves().firstNotNullOfOrNull { ctx -> ctx.reader().fieldInfos.firstOrNull { it.isParentField }?.name }
                }
                val lConfig = org.apache.lucene.index.IndexWriterConfig(null)
                if (parentField != null) lConfig.setParentField(parentField)
                org.apache.lucene.index.IndexWriter(lucene, lConfig).use { it.forceMerge(1) }
                val luceneCodecs = DirectoryReader.open(lucene).use { r ->
                    r.leaves().map { (it.reader() as org.apache.lucene.index.SegmentReader).segmentInfo.info.codec.name }
                }
                Lucene10IndexWriter(kucene, Lucene10IndexWriterConfig(parentField = parentField)).use { w ->
                    w.forceMerge(1)
                    w.commit()
                }
                val copy = ByteBuffersDirectory()
                for (file in kucene.listAll()) {
                    kucene.openInput(file).use { input ->
                        val bytes = ByteArray(input.length.toInt())
                        input.readBytes(bytes, 0, bytes.size)
                        copy.createOutput(file, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
                    }
                }
                DirectoryReader.open(copy).use { fromKucene ->
                    val kuceneCodecs = fromKucene.leaves().map { (it.reader() as org.apache.lucene.index.SegmentReader).segmentInfo.info.codec.name }
                    assertEquals(luceneCodecs, kuceneCodecs, "$name merged codecs")
                }
                DirectoryReader.open(lucene).use { lReader ->
                    Lucene10IndexReader.open(kucene).use { kIndex ->
                        val kReader = kIndex.asStoreReader()
                        assertEquals(lReader.leaves().size, kReader.leaves().size, "$name leaves")
                        for ((i, lCtx) in lReader.leaves().withIndex()) {
                            compareLeaf("$name merged leaf $i", lCtx.reader(), kReader.leaves()[i].reader as Lucene10LeafReader, kIndex.segments[i])
                        }
                    }
                }
            } catch (t: Throwable) {
                failures += "$name: ${t::class.simpleName}: ${t.message?.take(300)}"
            }
        }
        assertEquals(emptyList(), failures, failures.joinToString("\n"))
    }

    /**
     * Upgrading every 9.x and 10.0-10.5 index gives the same Lucene 10.6 index in Kucene as Lucene's `IndexUpgrader`,
     * with its default merge policy, and Lucene opens Kucene's result.
     */
    @Test
    fun upgradesEveryLucene9And10IndexLikeLucene() {
        val failures = ArrayList<String>()
        for (name in fixtures) {
            val (kucene, lucene) = fixture(name)
            if (runCatching { DirectoryReader.open(lucene).close() }.isFailure) continue
            try {
                // Index-sorted 9.11+ indexes carry a parent field; Lucene's writer must be told about it, as its own
                // backward-compatibility test does.
                val parentField = DirectoryReader.open(lucene).use { r ->
                    r.leaves().firstNotNullOfOrNull { ctx -> ctx.reader().fieldInfos.firstOrNull { it.isParentField }?.name }
                }
                val lConfig = org.apache.lucene.index.IndexWriterConfig(null)
                if (parentField != null) lConfig.setParentField(parentField)
                org.apache.lucene.index.IndexUpgrader(lucene, lConfig, false).upgrade()
                val luceneCodecs = DirectoryReader.open(lucene).use { r ->
                    r.leaves().map { (it.reader() as org.apache.lucene.index.SegmentReader).segmentInfo.info.codec.name }
                }
                Lucene10IndexWriter(kucene, Lucene10IndexWriterConfig(parentField = parentField)).use { w ->
                    w.upgrade()
                    w.commit()
                }
                val copy = ByteBuffersDirectory()
                for (file in kucene.listAll()) {
                    kucene.openInput(file).use { input ->
                        val bytes = ByteArray(input.length.toInt())
                        input.readBytes(bytes, 0, bytes.size)
                        copy.createOutput(file, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
                    }
                }
                DirectoryReader.open(copy).use { fromKucene ->
                    val kuceneCodecs = fromKucene.leaves().map { (it.reader() as org.apache.lucene.index.SegmentReader).segmentInfo.info.codec.name }
                    assertEquals(luceneCodecs, kuceneCodecs, "$name upgraded codecs")
                }
                DirectoryReader.open(lucene).use { lReader ->
                    Lucene10IndexReader.open(kucene).use { kIndex ->
                        val kReader = kIndex.asStoreReader()
                        assertEquals(lReader.leaves().size, kReader.leaves().size, "$name leaves")
                        for ((i, lCtx) in lReader.leaves().withIndex()) {
                            compareLeaf("$name upgraded leaf $i", lCtx.reader(), kReader.leaves()[i].reader as Lucene10LeafReader, kIndex.segments[i])
                        }
                    }
                }
            } catch (t: Throwable) {
                failures += "$name: ${t::class.simpleName}: ${t.message?.take(300)}"
            }
        }
        assertEquals(emptyList(), failures, failures.joinToString("\n"))
    }

    private fun readOne(name: String, kucene: ByteArrayDirectory, lucene: ByteBuffersDirectory) {
        // Some 10.4+ int7 HNSW indexes were written with the test framework's `Asserting` codec, which Lucene 10.6 itself
        // cannot open without lucene-test-framework; Kucene must refuse them too.
        val luceneFailure = runCatching { DirectoryReader.open(lucene).close() }.exceptionOrNull()
        if (luceneFailure != null) {
            assertFailsWith<Exception>("$name opens in Kucene but not in Lucene: $luceneFailure") { Lucene10IndexReader.open(kucene).close() }
            return
        }
        run {
            DirectoryReader.open(lucene).use { lReader ->
                Lucene10IndexReader.open(kucene).use { kIndex ->
                    val kReader = kIndex.asStoreReader()
                    assertEquals(lReader.leaves().size, kReader.leaves().size, "$name leaves")
                    assertEquals(lReader.maxDoc(), kReader.maxDoc, "$name maxDoc")
                    assertEquals(lReader.numDocs(), kReader.numDocs, "$name numDocs")
                    for ((i, lCtx) in lReader.leaves().withIndex()) {
                        compareLeaf("$name leaf $i", lCtx.reader(), kReader.leaves()[i].reader as Lucene10LeafReader, kIndex.segments[i])
                    }
                    compareKnn(name, lReader, kReader)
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
            if (fi.vectorDimension > 0) compareVectors(f, l, k, fi.name, fi.vectorEncoding)
        }
        compareTermVectors(where, l, k)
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

    /**
     * `Lucene9IndexReader` reads every 9.x index as Lucene does: terms, norms, stored fields, doc values, points,
     * vectors and term vectors, and so sorting, range and KNN queries.
     */
    @Test
    fun lucene9ReaderReadsEveryLucene9IndexLikeLucene() {
        val failures = ArrayList<String>()
        val names = fixtures.filter { Regex("""\.9\.\d+\.\d+""").containsMatchIn(it) }
        assertEquals(true, names.any { it.startsWith("dvupdates") } && names.any { it.startsWith("sorted") }, "fixtures: $names")
        var sorts = 0
        var ranges = 0
        var termVectors = 0
        for (name in names) {
            val (kucene, lucene) = fixture(name)
            try {
                DirectoryReader.open(lucene).use { lReader ->
                    Lucene9IndexReader.open(kucene).use { kReader ->
                        assertEquals(lReader.numDocs(), kReader.numDocs, "$name numDocs")
                        assertEquals(lReader.leaves().size, kReader.leaves().size, "$name leaves")
                        for ((i, lCtx) in lReader.leaves().withIndex()) {
                            val l = lCtx.reader()
                            val k = kReader.leaves()[i].reader
                            assertEquals(l.maxDoc(), k.maxDoc, "$name maxDoc")
                            for (doc in 0 until l.maxDoc()) assertEquals(l.liveDocs?.get(doc) ?: true, k.liveDocs?.get(doc) ?: true, "$name live $doc")
                            for (fi in l.fieldInfos) {
                                val f = "$name leaf $i ${fi.name}"
                                if (fi.indexOptions != org.apache.lucene.index.IndexOptions.NONE) compareTerms(f, l, k, fi.name)
                                if (fi.hasNorms()) compareNorms(f, l, k, fi.name)
                                if (fi.docValuesType != DocValuesType.NONE) compareDocValues(f, l, k, fi.name, fi.docValuesType)
                                if (fi.pointDimensionCount > 0) comparePoints(f, l, k, fi.name)
                                if (fi.vectorDimension > 0) compareVectors(f, l, k, fi.name, fi.vectorEncoding)
                            }
                            for (doc in 0 until l.maxDoc()) {
                                assertEquals(
                                    l.storedFields().document(doc).fields.map { it.name() to render(it) },
                                    k.storedFields().document(doc).fields.map { it.name to render(it.value) },
                                    "$name stored doc $doc",
                                )
                            }
                            termVectors += compareTermVectors("$name leaf $i", l, k)
                        }
                        sorts += compareSorts(name, lReader, kReader)
                        ranges += compareRanges(name, lReader, kReader)
                        compareKnn(name, lReader, kReader)
                    }
                }
            } catch (t: Throwable) {
                failures += "$name: ${t::class.simpleName}: ${t.message?.take(300)}"
            }
        }
        assertEquals(emptyList(), failures, failures.joinToString("\n"))
        assertEquals(true, sorts > 0 && ranges > 0 && termVectors > 0, "compared $sorts sorts, $ranges ranges, $termVectors term vectors")
    }

    /** Compares the term vectors the store API returns, and returns how many document fields had one. */
    private fun compareTermVectors(where: String, l: LeafReader, k: KLeafReader): Int {
        val lVectors = l.termVectors()
        val kVectors = k.termVectors()
        var compared = 0
        for (doc in 0 until l.maxDoc()) {
            val lFields = lVectors.get(doc)
            val kFields = kVectors.get(doc)
            assertEquals(lFields?.toSet().orEmpty(), kFields?.keys.orEmpty(), "$where term vector fields doc $doc")
            for (field in lFields?.toList().orEmpty()) {
                val lt = lFields!!.terms(field)
                val kt = kFields!!.getValue(field)
                assertEquals(lt.size(), kt.size(), "$where doc $doc $field size")
                assertEquals(lt.hasPositions(), kt.hasPositions(), "$where doc $doc $field hasPositions")
                assertEquals(lt.hasOffsets(), kt.hasOffsets(), "$where doc $doc $field hasOffsets")
                val lte = lt.iterator()
                val kte = kt.iterator()
                while (true) {
                    val term = lte.next()
                    assertEquals(term?.utf8ToString(), kte.next(), "$where doc $doc $field term")
                    if (term == null) break
                    val lp = lte.postings(null, PostingsEnum.ALL.toInt()).also { it.nextDoc() }
                    val kp = kte.postings(KPostingsEnum.ALL).also { it.nextDoc() }
                    assertEquals(lp.freq(), kp.freq(), "$where doc $doc $field freq")
                    if (lt.hasPositions() || lt.hasOffsets()) {
                        repeat(lp.freq()) {
                            assertEquals(
                                listOf(lp.nextPosition(), lp.startOffset(), lp.endOffset()),
                                listOf(kp.nextPosition(), kp.startOffset(), kp.endOffset()),
                                "$where doc $doc $field occurrence",
                            )
                        }
                    }
                }
                compared++
            }
        }
        return compared
    }

    /** Sorts by every numeric doc-values field, both ways. */
    private fun compareSorts(name: String, lReader: DirectoryReader, kReader: com.oddlyclever.kucene.store.index.IndexReader): Int {
        val fields = lReader.leaves().flatMap { c -> c.reader().fieldInfos.filter { it.docValuesType == DocValuesType.NUMERIC }.map { it.name } }.toSet()
        for (field in fields) {
            for (reverse in listOf(false, true)) {
                val l = org.apache.lucene.search.IndexSearcher(lReader).search(
                    org.apache.lucene.search.MatchAllDocsQuery(), 50,
                    org.apache.lucene.search.Sort(org.apache.lucene.search.SortField(field, org.apache.lucene.search.SortField.Type.LONG, reverse).also { it.setMissingValue(0L) }),
                )
                val k = com.oddlyclever.kucene.IndexSearcher(kReader).search(
                    com.oddlyclever.kucene.MatchAllDocsQuery, 50,
                    com.oddlyclever.kucene.Sort(listOf(com.oddlyclever.kucene.SortField.Numeric(field, reverse))),
                )
                assertEquals(l.scoreDocs.map { it.doc }, k.scoreDocs.map { it.docId }, "$name sort by $field reverse=$reverse")
            }
        }
        return fields.size
    }

    /** Runs a range query over half of each one-dimensional `int` or `long` point field's values. */
    private fun compareRanges(name: String, lReader: DirectoryReader, kReader: com.oddlyclever.kucene.store.index.IndexReader): Int {
        val fields = lReader.leaves().flatMap { c ->
            c.reader().fieldInfos.filter { it.pointDimensionCount == 1 && (it.name.startsWith("int") || it.name.startsWith("long")) }.map { it.name to it.pointNumBytes }
        }.toSet()
        for ((field, bytes) in fields) {
            for ((lo, hi) in listOf(0L to 33L, 10L to 20L, -5L to 1_000_000L)) {
                val query = if (bytes == 4) {
                    org.apache.lucene.document.IntPoint.newRangeQuery(field, lo.toInt(), hi.toInt())
                } else {
                    org.apache.lucene.document.LongPoint.newRangeQuery(field, lo, hi)
                }
                val expected = org.apache.lucene.search.IndexSearcher(lReader).count(query)
                assertEquals(expected, com.oddlyclever.kucene.IndexSearcher(kReader).count(com.oddlyclever.kucene.LongRangeQuery(field, lo, hi)), "$name $field in $lo..$hi")
                if (lo < 0) assertEquals(true, expected > 0, "$name $field has values")
            }
        }
        return fields.size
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

    private fun compareTerms(f: String, l: LeafReader, k: KLeafReader, field: String) {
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

    private fun compareNorms(f: String, l: LeafReader, k: KLeafReader, field: String) {
        val ln = l.getNormValues(field)
        val kn = k.norms(field)
        for (doc in 0 until l.maxDoc()) {
            val lHas = ln != null && ln.advanceExact(doc)
            val kHas = kn != null && kn.advanceExact(doc)
            assertEquals(lHas, kHas, "$f norm present doc $doc")
            if (lHas) assertEquals(ln!!.longValue(), kn!!.longValue(), "$f norm doc $doc")
        }
    }

    private fun compareDocValues(f: String, l: LeafReader, k: KLeafReader, field: String, type: DocValuesType) {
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

    private fun comparePoints(f: String, l: LeafReader, k: KLeafReader, field: String) {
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

    private fun compareVectors(f: String, l: LeafReader, k: KLeafReader, field: String, encoding: org.apache.lucene.index.VectorEncoding) {
        if (encoding == org.apache.lucene.index.VectorEncoding.FLOAT32) {
            val lv = l.getFloatVectorValues(field)
            val kv = k.floatVectorValues(field)!!
            assertEquals(lv.size(), kv.size(), "$f vector count")
            for (ord in 0 until lv.size()) {
                assertEquals(lv.ordToDoc(ord), kv.ordToDoc(ord), "$f vector doc $ord")
                kotlin.test.assertContentEquals(lv.vectorValue(ord), kv.vectorValue(ord), "$f vector $ord")
            }
        } else {
            val lv = l.getByteVectorValues(field)
            val kv = k.byteVectorValues(field)!!
            assertEquals(lv.size(), kv.size(), "$f vector count")
            for (ord in 0 until lv.size()) {
                assertEquals(lv.ordToDoc(ord), kv.ordToDoc(ord), "$f vector doc $ord")
                kotlin.test.assertContentEquals(lv.vectorValue(ord), kv.vectorValue(ord), "$f vector $ord")
            }
        }
    }

    /** KNN search over every float or byte vector field, with a few stored vectors and a fixed vector as targets. */
    private fun compareKnn(name: String, lReader: DirectoryReader, kReader: com.oddlyclever.kucene.store.index.IndexReader) {
        val ls = org.apache.lucene.search.IndexSearcher(lReader)
        val ks = com.oddlyclever.kucene.IndexSearcher(kReader)
        val fields = lReader.leaves().flatMap { ctx -> ctx.reader().fieldInfos.filter { it.vectorDimension > 0 }.map { it.name to it.vectorEncoding } }.toSet()
        for ((field, encoding) in fields) {
            for (k in intArrayOf(1, 3, 10)) {
                val targets = ArrayList<Any>()
                for (ctx in lReader.leaves()) {
                    if (encoding == org.apache.lucene.index.VectorEncoding.FLOAT32) {
                        val v = ctx.reader().getFloatVectorValues(field) ?: continue
                        for (ord in 0 until minOf(3, v.size())) targets += v.vectorValue(ord).copyOf()
                    } else {
                        val v = ctx.reader().getByteVectorValues(field) ?: continue
                        for (ord in 0 until minOf(3, v.size())) targets += v.vectorValue(ord).copyOf()
                    }
                }
                for (target in targets) {
                    val (lt, kt) = if (target is FloatArray) {
                        ls.search(org.apache.lucene.search.KnnFloatVectorQuery(field, target, k), k) to ks.search(com.oddlyclever.kucene.KnnFloatVectorQuery(field, target, k), k)
                    } else {
                        target as ByteArray
                        ls.search(org.apache.lucene.search.KnnByteVectorQuery(field, target, k), k) to ks.search(com.oddlyclever.kucene.KnnByteVectorQuery(field, target, k), k)
                    }
                    assertEquals(lt.scoreDocs.map { it.doc }, kt.scoreDocs.map { it.docId }, "$name knn $field k=$k docs")
                    for (i in lt.scoreDocs.indices) {
                        assertEquals(lt.scoreDocs[i].score, kt.scoreDocs[i].score, 1e-5f, "$name knn $field k=$k score $i")
                    }
                }
            }
        }
    }
}
