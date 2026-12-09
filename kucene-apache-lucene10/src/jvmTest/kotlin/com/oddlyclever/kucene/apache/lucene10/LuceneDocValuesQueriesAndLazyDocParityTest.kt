package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.BinaryRangeFieldRangeQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LazyDocument
import com.oddlyclever.kucene.RangeDocValuesField
import com.oddlyclever.kucene.SortedDocValuesSetQuery
import com.oddlyclever.kucene.SortedNumericDocValuesSetQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFields
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleRangeDocValuesField
import org.apache.lucene.document.Field
import org.apache.lucene.document.FloatRangeDocValuesField
import org.apache.lucene.document.IntRangeDocValuesField
import org.apache.lucene.document.LongRangeDocValuesField
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.document.StoredField
import org.apache.lucene.document.StringField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.misc.document.LazyDocument as LLazyDocument
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LuceneDocValuesQueriesAndLazyDocParityTest {
    private fun copyToByteArrayDir(lucene: ByteBuffersDirectory): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) {
            lucene.openInput(name, IOContext.DEFAULT).use { input ->
                val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
                dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
            }
        }
        return dir
    }

    @Test
    fun docValuesSetAndBinaryRangeQueriesMatchLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            w.addDocument(
                Document().apply {
                    add(StringField("id", "d0", Field.Store.YES))
                    add(NumericDocValuesField("num", 10L))
                    add(SortedNumericDocValuesField("snum", 5L))
                    add(SortedNumericDocValuesField("snum", 20L))
                    add(SortedDocValuesField("sstr", BytesRef("alpha")))
                    add(SortedSetDocValuesField("sset", BytesRef("blue")))
                    add(SortedSetDocValuesField("sset", BytesRef("red")))
                    add(LongRangeDocValuesField("lr", longArrayOf(0L), longArrayOf(10L)))
                    add(IntRangeDocValuesField("ir", intArrayOf(0, 0), intArrayOf(10, 10)))
                    add(DoubleRangeDocValuesField("dr", doubleArrayOf(1.0), doubleArrayOf(3.0)))
                    add(FloatRangeDocValuesField("fr", floatArrayOf(-2.0f), floatArrayOf(1.5f)))
                },
            )
            w.addDocument(
                Document().apply {
                    add(StringField("id", "d1", Field.Store.YES))
                    add(NumericDocValuesField("num", 25L))
                    add(SortedNumericDocValuesField("snum", 20L))
                    add(SortedNumericDocValuesField("snum", 40L))
                    add(SortedDocValuesField("sstr", BytesRef("beta")))
                    add(SortedSetDocValuesField("sset", BytesRef("green")))
                    add(LongRangeDocValuesField("lr", longArrayOf(8L), longArrayOf(20L)))
                    add(IntRangeDocValuesField("ir", intArrayOf(5, 5), intArrayOf(15, 15)))
                    add(DoubleRangeDocValuesField("dr", doubleArrayOf(2.5), doubleArrayOf(6.0)))
                    add(FloatRangeDocValuesField("fr", floatArrayOf(1.0f), floatArrayOf(4.0f)))
                },
            )
            w.addDocument(
                Document().apply {
                    add(StringField("id", "d2", Field.Store.YES))
                    add(NumericDocValuesField("num", 50L))
                    add(SortedDocValuesField("sstr", BytesRef("gamma")))
                    add(SortedSetDocValuesField("sset", BytesRef("red")))
                    add(SortedSetDocValuesField("sset", BytesRef("yellow")))
                    add(LongRangeDocValuesField("lr", longArrayOf(25L), longArrayOf(30L)))
                    add(IntRangeDocValuesField("ir", intArrayOf(20, 20), intArrayOf(30, 30)))
                    add(DoubleRangeDocValuesField("dr", doubleArrayOf(7.0), doubleArrayOf(9.0)))
                    add(FloatRangeDocValuesField("fr", floatArrayOf(5.0f), floatArrayOf(9.0f)))
                },
            )
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ls = LuceneSearcher(lr)
                val ks = IndexSearcher(kr)

                fun assertIds(label: String, lq: org.apache.lucene.search.Query, kq: com.oddlyclever.kucene.Query) {
                    val lIds = ls.search(lq, 20).scoreDocs.map { lr.storedFields().document(it.doc).get("id")!! }.toSet()
                    val kIds = ks.search(kq, 20).scoreDocs.map { ks.storedDocument(it.docId).get("id")!! }.toSet()
                    assertEquals(lIds, kIds, label)
                }

                assertIds(
                    "NumericDocValuesField.newSlowSetQuery",
                    NumericDocValuesField.newSlowSetQuery("num", 10L, 50L, 99L),
                    SortedNumericDocValuesSetQuery("num", 10L, 50L, 99L),
                )
                assertIds(
                    "SortedNumericDocValuesField.newSlowSetQuery",
                    SortedNumericDocValuesField.newSlowSetQuery("snum", 5L, 40L),
                    SortedNumericDocValuesSetQuery("snum", 5L, 40L),
                )
                assertIds(
                    "SortedDocValuesField.newSlowSetQuery",
                    SortedDocValuesField.newSlowSetQuery("sstr", listOf(BytesRef("alpha"), BytesRef("gamma"))),
                    SortedDocValuesSetQuery("sstr", "alpha", "gamma"),
                )
                assertIds(
                    "SortedSetDocValuesField.newSlowSetQuery",
                    SortedSetDocValuesField.newSlowSetQuery("sset", listOf(BytesRef("red"), BytesRef("purple"))),
                    SortedDocValuesSetQuery("sset", "red", "purple"),
                )
                assertIds(
                    "LongRangeDocValuesField.newSlowIntersectsQuery",
                    LongRangeDocValuesField.newSlowIntersectsQuery("lr", longArrayOf(9L), longArrayOf(12L)),
                    RangeDocValuesField.newSlowIntersectsQuery("lr", 9L, 12L),
                )
                assertIds(
                    "IntRangeDocValuesField.newSlowIntersectsQuery",
                    IntRangeDocValuesField.newSlowIntersectsQuery("ir", intArrayOf(6, 6), intArrayOf(11, 11)),
                    RangeDocValuesField.newSlowIntersectsQuery("ir", intArrayOf(6, 6), intArrayOf(11, 11)),
                )
                assertIds(
                    "DoubleRangeDocValuesField.newSlowIntersectsQuery",
                    DoubleRangeDocValuesField.newSlowIntersectsQuery("dr", doubleArrayOf(2.6), doubleArrayOf(3.0)),
                    RangeDocValuesField.newSlowIntersectsQuery("dr", 2.6, 3.0),
                )
                assertIds(
                    "FloatRangeDocValuesField.newSlowIntersectsQuery",
                    FloatRangeDocValuesField.newSlowIntersectsQuery("fr", floatArrayOf(1.25f), floatArrayOf(1.75f)),
                    RangeDocValuesField.newSlowIntersectsQuery("fr", 1.25f, 1.75f),
                )
                // Also verify BinaryRangeFieldRangeQuery directly against Lucene's range field encoding
                val emptyRange: BinaryRangeFieldRangeQuery =
                    RangeDocValuesField.newSlowIntersectsQuery("lr", 100L, 200L)
                assertEquals(emptySet(), ks.search(emptyRange, 20).scoreDocs.toSet())
            }
        }
    }

    @Test
    fun lazyDocumentMatchesLuceneMiscLazyDocument() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            w.addDocument(
                Document().apply {
                    add(StringField("title", "Lazy Doc", Field.Store.YES))
                    add(StringField("multi", "first", Field.Store.YES))
                    add(StringField("multi", "second", Field.Store.YES))
                    add(StoredField("bin", byteArrayOf(7, 8, 9)))
                    add(StoredField("unrequested", "skip"))
                },
            )
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val lLazy = LLazyDocument(lr, 0)
                val fiTitle = lr.leaves().first().reader().fieldInfos.fieldInfo("title")!!
                val fiMulti = lr.leaves().first().reader().fieldInfos.fieldInfo("multi")!!
                val fiBin = lr.leaves().first().reader().fieldInfos.fieldInfo("bin")!!
                val lTitle = lLazy.getField(fiTitle) as LLazyDocument.LazyField
                val lMulti0 = lLazy.getField(fiMulti) as LLazyDocument.LazyField
                val lMulti1 = lLazy.getField(fiMulti) as LLazyDocument.LazyField
                val lBin = lLazy.getField(fiBin) as LLazyDocument.LazyField

                var reads = 0
                val underlying = kr.storedFields()
                val counting = object : StoredFields {
                    override fun document(docId: Int): StoredDocument {
                        reads++
                        return underlying.document(docId)
                    }
                }
                val kLazy = LazyDocument(counting, 0)
                val kTitle = kLazy.getField(kr.leaves().first().reader.fieldInfos.fieldInfo("title")!!)
                val kMulti0 = kLazy.getField("multi")
                val kMulti1 = kLazy.getField("multi")
                val kBin = kLazy.getField("bin")

                assertFalse(lTitle.hasBeenLoaded())
                assertFalse(kTitle.hasBeenLoaded())
                assertEquals(0, reads)

                assertEquals(lTitle.stringValue(), kTitle.stringValue())
                assertTrue(lTitle.hasBeenLoaded())
                assertTrue(kTitle.hasBeenLoaded())
                assertEquals(1, reads)

                assertEquals(lMulti0.stringValue(), kMulti0.stringValue())
                assertEquals(lMulti1.stringValue(), kMulti1.stringValue())
                assertContentEquals(lBin.binaryValue()!!.bytes.copyOfRange(lBin.binaryValue()!!.offset, lBin.binaryValue()!!.offset + lBin.binaryValue()!!.length), kBin.binaryValue())
                assertEquals(1, reads)
            }
        }
    }
}
