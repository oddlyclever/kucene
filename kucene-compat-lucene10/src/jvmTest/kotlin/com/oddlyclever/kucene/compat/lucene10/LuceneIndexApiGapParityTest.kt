package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.AlreadyClosedException
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import com.oddlyclever.kucene.store.automaton.RegExp
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.MultiReader
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.ReaderUtil
import com.oddlyclever.kucene.store.index.Terms
import org.apache.lucene.document.BinaryDocValuesField
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.MultiReader as LuceneMultiReader
import org.apache.lucene.index.ReaderUtil as LuceneReaderUtil
import org.apache.lucene.index.Term
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.FixedBitSet as LuceneFixedBitSet
import org.apache.lucene.util.automaton.CompiledAutomaton as LuceneCompiledAutomaton
import org.apache.lucene.util.automaton.RegExp as LuceneRegExp
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Index API gaps closed under GitHub #1 behave as Lucene 10.6's do on a Lucene-written, multi-segment index. */
class LuceneIndexApiGapParityTest {
    private val words = listOf("apple", "apricot", "banana", "blueberry", "cherry", "date", "fig", "grape", "kiwi", "lemon")

    private fun build(): Pair<ByteBuffersDirectory, ByteArrayDirectory> {
        val random = Random(7)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(30)).use { w ->
            repeat(100) { i ->
                w.addDocument(Document().apply {
                    add(StringField("id", "$i", Field.Store.YES))
                    add(TextField("body", List(1 + random.nextInt(4)) { words.random(random) }.joinToString(" "), Field.Store.NO))
                    if (i % 3 != 0) add(NumericDocValuesField("n", random.nextLong(-50, 50)))
                    repeat(random.nextInt(4)) { add(SortedNumericDocValuesField("sn", random.nextLong(-20, 20))) }
                    if (i % 4 != 0) add(SortedDocValuesField("s", BytesRef(words.random(random))))
                    if (i % 5 != 0) add(BinaryDocValuesField("b", BytesRef("v$i")))
                })
            }
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return lucene to dir
    }

    @Test
    fun termsDocValuesAndPartitioningMatchLucene() {
        val (lucene, dir) = build()
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                for ((li, lctx) in lr.leaves().withIndex()) {
                    val l = lctx.reader()
                    val k = kr.leaves()[li].reader
                    val lt = l.terms("body")
                    val kt = Terms.getTerms(k, "body")
                    assertContentEquals(BytesRef.deepCopyOf(lt.min).bytes, kt.getMin())
                    assertContentEquals(BytesRef.deepCopyOf(lt.max).bytes, kt.getMax())
                    for (re in listOf("a.*", "b[lu].*", ".*e", "k.*|f.*")) {
                        val lte = lt.intersect(LuceneCompiledAutomaton(LuceneRegExp(re).toAutomaton()), null)
                        val lTerms = generateSequence { lte.next()?.utf8ToString() }.toList()
                        val kte = kt.intersect(CompiledAutomaton(RegExp(re).toAutomaton()))
                        assertEquals(lTerms, generateSequence { kte.next() }.toList(), "intersect $re")
                        val lte2 = lt.intersect(LuceneCompiledAutomaton(LuceneRegExp(re).toAutomaton()), BytesRef("b"))
                        val kte2 = kt.intersect(CompiledAutomaton(RegExp(re).toAutomaton()), "b")
                        assertEquals(generateSequence { lte2.next()?.utf8ToString() }.toList(), generateSequence { kte2.next() }.toList(), "intersect $re from b")
                    }
                    val lp = l.postings(Term("body", "cherry"), org.apache.lucene.index.PostingsEnum.FREQS.toInt())
                    val kp = k.postings("body", "cherry", PostingsEnum.FREQS)
                    assertEquals(lp == null, kp == null)
                    if (lp != null && kp != null) {
                        while (lp.nextDoc() != DocIdSetIterator.NO_MORE_DOCS) {
                            assertEquals(lp.docID(), kp.nextDoc()); assertEquals(lp.freq(), kp.freq())
                        }
                    }
                    assertEquals(null, k.postings("body", "nope"))

                    val maxDoc = l.maxDoc()
                    val lb = LuceneFixedBitSet(maxDoc); val kb = FixedBitSet(maxDoc)
                    l.getNumericDocValues("n").rangeIntoBitSet(0, maxDoc, -10, 25, lb, 0)
                    k.numericDocValues("n")!!.rangeIntoBitSet(0, maxDoc, -10, 25, kb, 0)
                    for (d in 0 until maxDoc) assertEquals(lb.get(d), kb.get(d), "numeric range doc $d")

                    val lsn = l.getSortedNumericDocValues("sn"); val ksn = k.sortedNumericDocValues("sn")!!
                    var d = lsn.nextDoc()
                    while (d != DocIdSetIterator.NO_MORE_DOCS) {
                        assertEquals(d, ksn.advance(d))
                        assertEquals(lsn.docValueCount(), ksn.docValueCount())
                        repeat(lsn.docValueCount()) { assertEquals(lsn.nextValue(), ksn.nextValue()) }
                        d = lsn.nextDoc()
                    }
                    val lb2 = LuceneFixedBitSet(maxDoc); val kb2 = FixedBitSet(maxDoc)
                    l.getSortedNumericDocValues("sn").rangeIntoBitSet(0, maxDoc, -5, 5, lb2, 0)
                    k.sortedNumericDocValues("sn")!!.rangeIntoBitSet(0, maxDoc, -5, 5, kb2, 0)
                    for (x in 0 until maxDoc) assertEquals(lb2.get(x), kb2.get(x), "sorted numeric range doc $x")

                    val lb3 = LuceneFixedBitSet(maxDoc); val kb3 = FixedBitSet(maxDoc)
                    l.getSortedDocValues("s").ordinalRangeIntoBitSet(0, maxDoc, 1, 3, lb3, 0)
                    k.sortedDocValues("s")!!.ordinalRangeIntoBitSet(0, maxDoc, 1, 3, kb3, 0)
                    for (x in 0 until maxDoc) assertEquals(lb3.get(x), kb3.get(x), "ordinal range doc $x")
                    for (re in listOf("b.*", "kiwi", ".*")) {
                        val li2 = l.getSortedDocValues("s").intersect(LuceneCompiledAutomaton(LuceneRegExp(re).toAutomaton()))
                        val ki2 = k.sortedDocValues("s")!!.intersect(CompiledAutomaton(RegExp(re).toAutomaton()))
                        assertEquals(generateSequence { li2.next()?.utf8ToString() }.toList(), generateSequence { ki2.next() }.toList(), "dv intersect $re")
                    }

                    val docs = (0 until maxDoc step 3).toList().toIntArray()
                    val lv = arrayOfNulls<BytesRef>(docs.size); val kv = arrayOfNulls<ByteArray>(docs.size)
                    l.getBinaryDocValues("b").binaryValues(docs.size, docs, lv)
                    k.binaryDocValues("b")!!.binaryValues(docs.size, docs, kv)
                    for (i in docs.indices) assertEquals(lv[i]?.utf8ToString(), kv[i]?.decodeToString(), "binary doc ${docs[i]}")
                }
                val searcher = org.apache.lucene.search.IndexSearcher(lr)
                for (w in words + "nope") {
                    val lts = org.apache.lucene.index.TermStates.build(searcher, Term("body", w), true)
                    val kts = com.oddlyclever.kucene.store.index.TermStates.build(kr, "body", w, true)
                    assertEquals(lts.docFreq(), kts.docFreq(), "TermStates docFreq $w")
                    assertEquals(lts.totalTermFreq(), kts.totalTermFreq(), "TermStates totalTermFreq $w")
                    assertTrue(kts.wasBuiltFor(kr))
                }
                val hits = intArrayOf(95, 3, 60, 31, 0, 99, 45, 30, 29)
                val lp = LuceneReaderUtil.partitionByLeaf(hits, lr.leaves())
                val kp = ReaderUtil.partitionByLeaf(hits, kr.leaves())
                for (i in lr.leaves().indices) {
                    assertContentEquals(lp.docIdsByLeaf()[i], kp.docIdsByLeaf[i])
                    assertContentEquals(lp.ordinalsByLeaf()[i], kp.ordinalsByLeaf[i])
                }
            }
        }
    }

    @Test
    fun vectorSimilarityCompareMatchesLucene() {
        val random = Random(5)
        for (dim in listOf(3, 32, 33, 128)) repeat(20) {
            val fa = FloatArray(dim) { random.nextFloat() * 2 - 1 }
            val fb = FloatArray(dim) { random.nextFloat() * 2 - 1 }
            val ba = ByteArray(dim) { random.nextInt(-128, 128).toByte() }
            val bb = ByteArray(dim) { random.nextInt(-128, 128).toByte() }
            for (f in com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction.entries) {
                val l = org.apache.lucene.index.VectorSimilarityFunction.valueOf(
                    mapOf("Euclidean" to "EUCLIDEAN", "DotProduct" to "DOT_PRODUCT", "Cosine" to "COSINE", "MaximumInnerProduct" to "MAXIMUM_INNER_PRODUCT").getValue(f.name),
                )
                assertEquals(l.compare(ba, bb), f.compare(ba, bb), "$f bytes dim $dim")
                // Lucene fuses multiply-adds where the CPU has fast FMA; allow for that last-bit rounding.
                val lf = l.compare(fa, fb); val kf = f.compare(fa, fb)
                assertTrue(kotlin.math.abs(lf - kf) <= 1e-6f * maxOf(1f, kotlin.math.abs(lf)), "$f floats dim $dim: $lf vs $kf")
            }
        }
    }

    @Test
    fun referenceCountingMatchesLucene() {
        val (lucene, dir) = build()
        val l = DirectoryReader.open(lucene)
        val k: IndexReader = Lucene10IndexReader.open(dir).asStoreReader()
        assertEquals(l.refCount, k.getRefCount())
        l.incRef(); k.incRef()
        assertEquals(l.refCount, k.getRefCount())
        l.close(); k.close()
        assertEquals(l.refCount, k.getRefCount())
        l.close(); k.close() // a second close is a no-op
        assertEquals(l.refCount, k.getRefCount())
        l.decRef(); k.decRef()
        assertEquals(l.refCount, k.getRefCount())
        assertFalse(l.tryIncRef()); assertFalse(k.tryIncRef())
        assertFailsWith<org.apache.lucene.store.AlreadyClosedException> { l.incRef() }
        assertFailsWith<AlreadyClosedException> { k.incRef() }

        // A MultiReader that does not own its readers holds a reference to each while it lives.
        val l2 = DirectoryReader.open(lucene)
        val k2: IndexReader = Lucene10IndexReader.open(dir).asStoreReader()
        var lClosed = false; var kClosed = false
        l2.readerCacheHelper.addClosedListener { lClosed = true }
        k2.getReaderCacheHelper()!!.addClosedListener { kClosed = true }
        val lm = LuceneMultiReader(arrayOf(l2), false)
        val km = MultiReader(listOf(k2), closeSubReaders = false)
        assertEquals(l2.refCount, k2.getRefCount())
        l2.close(); k2.close()
        assertEquals(lClosed, kClosed); assertFalse(kClosed)
        lm.close(); km.close()
        assertEquals(l2.refCount, k2.getRefCount())
        assertTrue(lClosed); assertTrue(kClosed)
    }
}
