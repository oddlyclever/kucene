package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.BigIntegerPoint
import com.oddlyclever.kucene.BinaryPoint
import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.FeatureField
import com.oddlyclever.kucene.FunctionMatchQuery
import com.oddlyclever.kucene.FunctionQuery
import com.oddlyclever.kucene.FunctionScoreQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Int128
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.PayloadMatchOperation
import com.oddlyclever.kucene.PayloadMatcherFactory
import com.oddlyclever.kucene.PayloadType
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.BinaryPoint as LBinaryPoint
import org.apache.lucene.document.Document
import org.apache.lucene.document.FeatureField as LFeatureField
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.queries.function.FunctionMatchQuery as LFunctionMatchQuery
import org.apache.lucene.queries.function.FunctionScoreQuery as LFunctionScoreQuery
import org.apache.lucene.queries.payloads.PayloadMatcherFactory as LPayloadMatcherFactory
import org.apache.lucene.queries.payloads.SpanPayloadCheckQuery.MatchOperation as LMatchOp
import org.apache.lucene.queries.payloads.SpanPayloadCheckQuery.PayloadType as LPayloadType
import org.apache.lucene.sandbox.document.BigIntegerPoint as LBigIntegerPoint
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LMatchAllDocsQuery
import org.apache.lucene.search.Sort as LSort
import org.apache.lucene.search.TermQuery as LTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import java.math.BigInteger
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LucenePointsFeatureAndPayloadParityTest {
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
    fun binaryPointAndBigIntegerPointMatchLucene10() {
        val testBigs = listOf(
            LBigIntegerPoint.MIN_VALUE,
            BigInteger.valueOf(-1).shiftLeft(100),
            BigInteger.ONE.shiftLeft(64).negate().subtract(BigInteger.ONE),
            BigInteger.valueOf(-1),
            BigInteger.ZERO,
            BigInteger.ONE,
            BigInteger.ONE.shiftLeft(64).add(BigInteger.ONE),
            BigInteger.ONE.shiftLeft(100),
            LBigIntegerPoint.MAX_VALUE,
        )
        for (b in testBigs) {
            val lEnc = ByteArray(16).also { LBigIntegerPoint.encodeDimension(b, it, 0) }
            val kVal = Int128.parse(b.toString())
            val kEnc = BigIntegerPoint.encode(kVal)
            assertContentEquals(lEnc, kEnc, "encode($b)")
            assertEquals(b.toString(), BigIntegerPoint.decodeDimension(lEnc).toString(), "decode($b)")
        }

        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            fun add(id: String, b1: ByteArray, b2a: ByteArray, b2b: ByteArray, big: BigInteger, big2b: BigInteger) =
                Document().apply {
                    add(StringField("id", id, Field.Store.YES))
                    add(LBinaryPoint("b1", b1))
                    add(LBinaryPoint("b2", b2a, b2b))
                    add(LBigIntegerPoint("big", big))
                    add(LBigIntegerPoint("big2", big, big2b))
                }
            w.addDocument(
                add(
                    "d0",
                    byteArrayOf(0x01, 0x05),
                    byteArrayOf(0x00, 0x10),
                    byteArrayOf(0x00, 0x20),
                    BigInteger.ONE.shiftLeft(90).negate(),
                    BigInteger.TEN,
                ),
            )
            w.addDocument(
                add(
                    "d1",
                    byteArrayOf(0x02, 0x80.toByte()),
                    byteArrayOf(0x00, 0x15),
                    byteArrayOf(0x00, 0x25),
                    BigInteger.valueOf(42),
                    BigInteger.valueOf(20),
                ),
            )
            w.addDocument(
                add(
                    "d2",
                    byteArrayOf(0x7F, 0x00),
                    byteArrayOf(0x00, 0x30),
                    byteArrayOf(0x00, 0x40),
                    BigInteger.ONE.shiftLeft(100),
                    BigInteger.valueOf(30),
                ),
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
                    "BinaryPoint.newExactQuery",
                    LBinaryPoint.newExactQuery("b1", byteArrayOf(0x02, 0x80.toByte())),
                    BinaryPoint.newExactQuery("b1", byteArrayOf(0x02, 0x80.toByte())),
                )
                assertIds(
                    "BinaryPoint.newRangeQuery(1D)",
                    LBinaryPoint.newRangeQuery("b1", byteArrayOf(0x01, 0x00), byteArrayOf(0x03, 0x00)),
                    BinaryPoint.newRangeQuery("b1", byteArrayOf(0x01, 0x00), byteArrayOf(0x03, 0x00)),
                )
                assertIds(
                    "BinaryPoint.newRangeQuery(2D)",
                    LBinaryPoint.newRangeQuery(
                        "b2",
                        arrayOf(byteArrayOf(0x00, 0x10), byteArrayOf(0x00, 0x22)),
                        arrayOf(byteArrayOf(0x00, 0x20), byteArrayOf(0x00, 0x30)),
                    ),
                    BinaryPoint.newRangeQuery(
                        "b2",
                        arrayOf(byteArrayOf(0x00, 0x10), byteArrayOf(0x00, 0x22)),
                        arrayOf(byteArrayOf(0x00, 0x20), byteArrayOf(0x00, 0x30)),
                    ),
                )
                assertIds(
                    "BinaryPoint.newSetQuery",
                    LBinaryPoint.newSetQuery("b1", byteArrayOf(0x01, 0x05), byteArrayOf(0x7F, 0x00)),
                    BinaryPoint.newSetQuery("b1", byteArrayOf(0x01, 0x05), byteArrayOf(0x7F, 0x00)),
                )

                val negBig = BigInteger.ONE.shiftLeft(90).negate()
                val posBig = BigInteger.ONE.shiftLeft(100)
                assertIds(
                    "BigIntegerPoint.newExactQuery",
                    LBigIntegerPoint.newExactQuery("big", negBig),
                    BigIntegerPoint.newExactQuery("big", Int128.parse(negBig.toString())),
                )
                assertIds(
                    "BigIntegerPoint.newRangeQuery(1D)",
                    LBigIntegerPoint.newRangeQuery("big", BigInteger.valueOf(-100), posBig),
                    BigIntegerPoint.newRangeQuery("big", Int128.fromLong(-100), Int128.parse(posBig.toString())),
                )
                assertIds(
                    "BigIntegerPoint.newRangeQuery(2D)",
                    LBigIntegerPoint.newRangeQuery(
                        "big2",
                        arrayOf(BigInteger.ZERO, BigInteger.valueOf(15)),
                        arrayOf(posBig, BigInteger.valueOf(25)),
                    ),
                    BigIntegerPoint.newRangeQuery(
                        "big2",
                        arrayOf(Int128.ZERO, Int128.fromLong(15)),
                        arrayOf(Int128.parse(posBig.toString()), Int128.fromLong(25)),
                    ),
                )
                assertIds(
                    "BigIntegerPoint.newSetQuery",
                    LBigIntegerPoint.newSetQuery("big", negBig, BigInteger.valueOf(42)),
                    BigIntegerPoint.newSetQuery("big", Int128.parse(negBig.toString()), Int128.fromLong(42)),
                )
            }
        }
    }

    @Test
    fun featureDoubleValuesAndSortFieldMatchLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(StandardAnalyzer())).use { w ->
            w.addDocument(
                Document().apply {
                    add(StringField("id", "d0", Field.Store.YES))
                    add(TextField("body", "lucene search engine", Field.Store.NO))
                    add(LFeatureField("feat", "pr", 3.5f))
                },
            )
            w.addDocument(
                Document().apply {
                    add(StringField("id", "d1", Field.Store.YES))
                    add(TextField("body", "search engine", Field.Store.NO))
                    // no "pr" feature on d1
                },
            )
            w.addDocument(
                Document().apply {
                    add(StringField("id", "d2", Field.Store.YES))
                    add(TextField("body", "lucene ranking engine", Field.Store.NO))
                    add(LFeatureField("feat", "pr", 15.25f))
                },
            )
            w.addDocument(
                Document().apply {
                    add(StringField("id", "d3", Field.Store.YES))
                    add(TextField("body", "search engine", Field.Store.NO))
                    add(LFeatureField("feat", "pr", 1.25f))
                },
            )
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ls = LuceneSearcher(lr)
                val ks = IndexSearcher(kr)

                // 1. FunctionQuery / FunctionScoreQuery(MatchAllDocsQuery) using FeatureField.newDoubleValues
                val lFq = LFunctionScoreQuery(LMatchAllDocsQuery(), LFeatureField.newDoubleValues("feat", "pr"))
                val kFsqAll = FunctionScoreQuery(MatchAllDocsQuery, FeatureField.newDoubleValues("feat", "pr"))
                val lScores = ls.search(lFq, 10).scoreDocs.associate { lr.storedFields().document(it.doc).get("id")!! to it.score }
                val kScores = ks.search(kFsqAll, 10).scoreDocs.associate { ks.storedDocument(it.docId).get("id")!! to it.score.toFloat() }
                assertEquals(lScores, kScores)
                val kFq = FunctionQuery(FeatureField.newDoubleValues("feat", "pr"))
                val kFqScores = ks.search(kFq, 10).scoreDocs.associate { ks.storedDocument(it.docId).get("id")!! to it.score.toFloat() }
                assertEquals(lScores, kFqScores)

                // 2. FunctionMatchQuery omits docs missing the feature (d1 does not match)
                val lFmq = LFunctionMatchQuery(LFeatureField.newDoubleValues("feat", "pr")) { v -> v > 2.0 }
                val kFmq = FunctionMatchQuery(DoubleValuesSource.fromFeature("feat", "pr")) { v -> v > 2.0 }
                assertEquals(
                    ls.search(lFmq, 10).scoreDocs.map { lr.storedFields().document(it.doc).get("id")!! }.toSet(),
                    ks.search(kFmq, 10).scoreDocs.map { ks.storedDocument(it.docId).get("id")!! }.toSet(),
                )

                // 3. FunctionScoreQuery
                val lFsq = LFunctionScoreQuery(LTermQuery(Term("body", "search")), LFeatureField.newDoubleValues("feat", "pr"))
                val kFsq = FunctionScoreQuery(TermQuery("body", "search"), FeatureField.newDoubleValues("feat", "pr"))
                assertEquals(
                    ls.search(lFsq, 10).scoreDocs.associate { lr.storedFields().document(it.doc).get("id")!! to it.score },
                    ks.search(kFsq, 10).scoreDocs.associate { ks.storedDocument(it.docId).get("id")!! to it.score.toFloat() },
                )

                // 4. FeatureField.newFeatureSort (descending float order, missing treated as 0)
                val lSorted = ls.search(LMatchAllDocsQuery(), 10, LSort(LFeatureField.newFeatureSort("feat", "pr")))
                val kSorted = ks.search(MatchAllDocsQuery, 10, Sort(listOf(FeatureField.newFeatureSort("feat", "pr"))))
                assertEquals(
                    lSorted.scoreDocs.map { lr.storedFields().document(it.doc).get("id")!! },
                    kSorted.scoreDocs.map { ks.storedDocument(it.docId).get("id")!! },
                )
            }
        }
    }

    @Test
    fun payloadMatcherFactoryMatchesLucene10() {
        fun intBytes(v: Int): ByteArray = ByteBuffer.allocate(4).putInt(v).array()
        fun floatBytes(f: Float): ByteArray = ByteBuffer.allocate(4).putFloat(f).array()

        val opPairs = listOf(
            LMatchOp.EQ to PayloadMatchOperation.Eq,
            LMatchOp.LT to PayloadMatchOperation.Lt,
            LMatchOp.LTE to PayloadMatchOperation.Lte,
            LMatchOp.GT to PayloadMatchOperation.Gt,
            LMatchOp.GTE to PayloadMatchOperation.Gte,
        )

        val intPairs = listOf(intBytes(-5), intBytes(0), intBytes(10))
        for ((lo, ko) in opPairs) {
            val lm = LPayloadMatcherFactory.createMatcherForOpAndType(LPayloadType.INT, lo)
            val km = PayloadMatcherFactory.createMatcherForOpAndType(PayloadType.Int, ko)
            for (s in intPairs) for (p in intPairs) {
                assertEquals(lm.comparePayload(BytesRef(s), BytesRef(p)), km.comparePayload(s, p), "INT $ko")
            }
        }

        val floatPairs = listOf(floatBytes(-1.5f), floatBytes(0f), floatBytes(3.5f), floatBytes(Float.NaN))
        for ((lo, ko) in opPairs) {
            val lm = LPayloadMatcherFactory.createMatcherForOpAndType(LPayloadType.FLOAT, lo)
            val km = PayloadMatcherFactory.createMatcherForOpAndType(PayloadType.Float, ko)
            for (s in floatPairs) for (p in floatPairs) {
                assertEquals(lm.comparePayload(BytesRef(s), BytesRef(p)), km.comparePayload(s, p), "FLOAT $ko")
            }
        }

        val strPairs = listOf("alpha".encodeToByteArray(), "beta".encodeToByteArray(), "gamma".encodeToByteArray())
        for ((lo, ko) in opPairs) {
            val lm = LPayloadMatcherFactory.createMatcherForOpAndType(LPayloadType.STRING, lo)
            val km = PayloadMatcherFactory.createMatcherForOpAndType(PayloadType.String, ko)
            for (s in strPairs) for (p in strPairs) {
                assertEquals(lm.comparePayload(BytesRef(s), BytesRef(p)), km.comparePayload(s, p), "STRING $ko")
            }
        }
    }
}
