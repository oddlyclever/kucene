package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.SortedNumericSelector as KuceneSortedNumericSelector
import com.oddlyclever.kucene.SortedSetSelector as KuceneSortedSetSelector
import com.oddlyclever.kucene.store.MMapDirectory
import com.oddlyclever.kucene.store.index.BitSetIterator as KuceneBitSetIterator
import com.oddlyclever.kucene.store.index.ConjunctionUtils as KuceneConjunctionUtils
import com.oddlyclever.kucene.store.index.DocIdSetIterator as KuceneDocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValues as KuceneDocValues
import com.oddlyclever.kucene.store.index.FixedBitSet as KuceneFixedBitSet
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.BinaryDocValuesField
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.DocValues as LuceneDocValues
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.ConjunctionUtils as LuceneConjunctionUtils
import org.apache.lucene.search.DocIdSetIterator as LuceneDocIdSetIterator
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.search.SortedNumericSelector as LuceneSortedNumericSelector
import org.apache.lucene.search.SortedSetSelector as LuceneSortedSetSelector
import org.apache.lucene.store.FSDirectory
import org.apache.lucene.util.BitSetIterator as LuceneBitSetIterator
import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.FixedBitSet as LuceneFixedBitSet
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LuceneDocValuesAndSelectorsParityTest {

    private fun buildFixture(dir: Path) {
        fun addDoc(writer: IndexWriter, id: String, num: Long?, snums: List<Long>, str: String?, sstrs: List<String>, bin: ByteArray?) {
            val doc = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                if (num != null) add(NumericDocValuesField("num", num))
                for (v in snums) add(SortedNumericDocValuesField("snum", v))
                if (str != null) add(SortedDocValuesField("str", BytesRef(str)))
                for (s in sstrs) add(SortedSetDocValuesField("sstr", BytesRef(s)))
                if (bin != null) add(BinaryDocValuesField("bin", BytesRef(bin)))
            }
            writer.addDocument(doc)
        }

        FSDirectory.open(dir).use { luceneDir ->
            IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                addDoc(writer, "d0", 10L, listOf(5L, 20L, 50L), "cat", listOf("a", "m", "z"), byteArrayOf(1, 2))
                addDoc(writer, "d1", null, listOf(-3L, 7L), null, listOf("b", "d", "f", "h"), null)
                writer.commit()

                addDoc(writer, "d2", 99L, emptyList(), "fox", listOf("x"), byteArrayOf(9))
                writer.commit()
            }
        }
    }

    @Test
    fun iteratorsDocValuesAndSelectorsMatchLucene10() {
        // 1. DocIdSetIterator.range / all / empty + ConjunctionUtils parity
        val lRange = LuceneDocIdSetIterator.range(2, 7)
        val kRange = KuceneDocIdSetIterator.range(2, 7)
        val lEven = LuceneFixedBitSet(10).apply { set(0); set(2); set(4); set(6); set(8) }
        val kEven = KuceneFixedBitSet(10).apply { set(0); set(2); set(4); set(6); set(8) }
        val lConj = LuceneConjunctionUtils.intersectIterators(listOf(lRange, LuceneBitSetIterator(lEven, 5L)))
        val kConj = KuceneConjunctionUtils.intersectIterators(listOf(kRange, KuceneBitSetIterator(kEven)))
        while (true) {
            val ld = lConj.nextDoc()
            val kd = kConj.nextDoc()
            assertEquals(ld, kd)
            if (ld == LuceneDocIdSetIterator.NO_MORE_DOCS) break
        }

        val dir = Files.createTempDirectory("kucene_dv_selectors_parity")
        try {
            buildFixture(dir)
            FSDirectory.open(dir).use { lDir ->
                DirectoryReader.open(lDir).use { lReader ->
                    Lucene10IndexReader.open(MMapDirectory(dir)).use { kBase ->
                        val kReader = kBase.asStoreReader()

                        for (leafIdx in lReader.leaves().indices) {
                            val lLeaf = lReader.leaves()[leafIdx].reader()
                            val kLeaf = kReader.leaves()[leafIdx].reader
                            val maxDoc = lLeaf.maxDoc()

                            // Wrong type check parity
                            assertFailsWith<IllegalStateException> { LuceneDocValues.getNumeric(lLeaf, "str") }
                            assertFailsWith<IllegalStateException> { KuceneDocValues.getNumeric(kLeaf, "str") }

                            // BinaryDocValues
                            val lBin = LuceneDocValues.getBinary(lLeaf, "bin")
                            val kBin = KuceneDocValues.getBinary(kLeaf, "bin")
                            for (d in 0 until maxDoc) {
                                val la = lBin.advanceExact(d)
                                val ka = kBin.advanceExact(d)
                                assertEquals(la, ka)
                                if (la) assertContentEquals(lBin.binaryValue().bytes.copyOfRange(lBin.binaryValue().offset, lBin.binaryValue().offset + lBin.binaryValue().length), kBin.binaryValue())
                            }

                            // SortedNumericSelector MIN / MAX
                            for ((lSel, kSel) in listOf(
                                LuceneSortedNumericSelector.Type.MIN to KuceneSortedNumericSelector.Min,
                                LuceneSortedNumericSelector.Type.MAX to KuceneSortedNumericSelector.Max,
                            )) {
                                val lSn = LuceneSortedNumericSelector.wrap(LuceneDocValues.getSortedNumeric(lLeaf, "snum"), lSel, LuceneSortField.Type.LONG)
                                val kSn = KuceneSortedNumericSelector.wrap(KuceneDocValues.getSortedNumeric(kLeaf, "snum"), kSel)
                                for (d in 0 until maxDoc) {
                                    val la = lSn.advanceExact(d)
                                    val ka = kSn.advanceExact(d)
                                    assertEquals(la, ka)
                                    if (la) assertEquals(lSn.longValue(), kSn.longValue())
                                }
                            }

                            // SortedSetSelector MIN / MAX / MIDDLE_MIN / MIDDLE_MAX
                            for ((lSel, kSel) in listOf(
                                LuceneSortedSetSelector.Type.MIN to KuceneSortedSetSelector.Min,
                                LuceneSortedSetSelector.Type.MAX to KuceneSortedSetSelector.Max,
                                LuceneSortedSetSelector.Type.MIDDLE_MIN to KuceneSortedSetSelector.MiddleMin,
                                LuceneSortedSetSelector.Type.MIDDLE_MAX to KuceneSortedSetSelector.MiddleMax,
                            )) {
                                val lSs = LuceneSortedSetSelector.wrap(LuceneDocValues.getSortedSet(lLeaf, "sstr"), lSel)
                                val kSs = KuceneSortedSetSelector.wrap(KuceneDocValues.getSortedSet(kLeaf, "sstr"), kSel)
                                for (d in 0 until maxDoc) {
                                    val la = lSs.advanceExact(d)
                                    val ka = kSs.advanceExact(d)
                                    assertEquals(la, ka)
                                    if (la) assertEquals(lSs.lookupOrd(lSs.ordValue()).utf8ToString(), kSs.stringValue())
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
