package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FilterLeafReader
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.BinaryDocValuesField as LuceneBinaryDocValuesField
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.DoubleDocValuesField as LuceneDoubleDocValuesField
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.FloatDocValuesField as LuceneFloatDocValuesField
import org.apache.lucene.document.NumericDocValuesField as LuceneNumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField as LuceneSortedDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField as LuceneSortedNumericDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField as LuceneSortedSetDocValuesField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.NoMergePolicy
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.queries.function.FunctionQuery as LuceneFunctionQuery
import org.apache.lucene.queries.function.FunctionRangeQuery as LuceneFunctionRangeQuery
import org.apache.lucene.queries.function.FunctionValues as LuceneFunctionValues
import org.apache.lucene.queries.function.IndexReaderFunctions as LuceneIndexReaderFunctions
import org.apache.lucene.queries.function.ValueSource as LuceneValueSource
import org.apache.lucene.queries.function.docvalues.DocTermsIndexDocValues as LuceneDocTermsIndexDocValues
import org.apache.lucene.queries.function.valuesource.BytesRefFieldSource as LuceneBytesRefFieldSource
import org.apache.lucene.queries.function.valuesource.ConstValueSource as LuceneConstValueSource
import org.apache.lucene.queries.function.valuesource.DoubleConstValueSource as LuceneDoubleConstValueSource
import org.apache.lucene.queries.function.valuesource.DoubleFieldSource as LuceneDoubleFieldSource
import org.apache.lucene.queries.function.valuesource.EnumFieldSource as LuceneEnumFieldSource
import org.apache.lucene.queries.function.valuesource.FloatFieldSource as LuceneFloatFieldSource
import org.apache.lucene.queries.function.valuesource.IntFieldSource as LuceneIntFieldSource
import org.apache.lucene.queries.function.valuesource.LiteralValueSource as LuceneLiteralValueSource
import org.apache.lucene.queries.function.valuesource.LongFieldSource as LuceneLongFieldSource
import org.apache.lucene.queries.function.valuesource.MultiValuedDoubleFieldSource as LuceneMultiValuedDoubleFieldSource
import org.apache.lucene.queries.function.valuesource.MultiValuedFloatFieldSource as LuceneMultiValuedFloatFieldSource
import org.apache.lucene.queries.function.valuesource.MultiValuedIntFieldSource as LuceneMultiValuedIntFieldSource
import org.apache.lucene.queries.function.valuesource.MultiValuedLongFieldSource as LuceneMultiValuedLongFieldSource
import org.apache.lucene.queries.function.valuesource.SortedSetFieldSource as LuceneSortedSetFieldSource
import org.apache.lucene.queries.function.valuesource.VectorValueSource as LuceneVectorValueSource
import org.apache.lucene.search.DocIdSetIterator as LuceneDISI
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.SortedNumericSelector as LuceneSortedNumericSelector
import org.apache.lucene.search.SortedSetSelector as LuceneSortedSetSelector
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.NumericUtils
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneValueSourceFieldParityTest {

    @Test
    fun fieldSourcesConstVectorAndIndexReaderFunctionsMatchLucene106() {
        val kIdx = InMemoryIndex()
        val lDir = ByteBuffersDirectory()

        fun addDocs(lw: IndexWriter) {
            val rows = listOf(
                Triple("d0", "search engine lucene", 10 to 1.5f),
                Triple("d1", "delete me doc", 20 to -3.25f),
                Triple("d2", "lucene vector index", 30 to 4.75f),
            )
            val doubles = listOf(2.5, 9.25, -4.5)
            val enums = listOf(1, 2, 1)
            val tags = listOf(listOf("zeta", "alpha"), listOf("mid"), listOf("omega", "beta", "gamma"))
            val mInts = listOf(listOf(3L, 9L), listOf(12L), listOf(-5L, 7L))
            val mFloats = listOf(listOf(-2.5f, 6.5f), listOf(1.25f), listOf(-10.0f, -1.5f))
            val mDoubles = listOf(listOf(-0.5, 4.25), listOf(3.0), listOf(10.0, 2.0))

            for ((i, row) in rows.withIndex()) {
                val (id, body, pair) = row
                val (iv, fv) = pair
                val dv = doubles[i]
                val ev = enums[i]
                val kDoc = Document(
                    buildList {
                        add(StringField("id", id, stored = true))
                        add(TextField("body", body, stored = true))
                        add(NumericDocValuesField("i", iv.toLong()))
                        add(NumericDocValuesField("l", iv.toLong() * 100L))
                        add(FloatDocValuesField("f", fv))
                        add(DoubleDocValuesField("d", dv))
                        add(BinaryDocValuesField("b", "bin_$id".encodeToByteArray()))
                        add(SortedDocValuesField("s", tags[i].first()))
                        add(NumericDocValuesField("role", ev.toLong()))
                        for (t in tags[i]) add(SortedSetDocValuesField("ss", t))
                        for (m in mInts[i]) {
                            add(SortedNumericDocValuesField("mi", m))
                            add(SortedNumericDocValuesField("ml", m * 10L))
                        }
                        for (mf in mFloats[i]) {
                            add(SortedNumericDocValuesField("mf", FloatPoint.sortableFloatInt(mf).toLong()))
                        }
                        for (md in mDoubles[i]) {
                            add(SortedNumericDocValuesField("md", DoublePoint.sortableDoubleLong(md)))
                        }
                    },
                )
                kIdx.addDocument(kDoc)

                val lDoc = LuceneDocument().apply {
                    add(LuceneStringField("id", id, LuceneField.Store.YES))
                    add(LuceneTextField("body", body, LuceneField.Store.YES))
                    add(LuceneNumericDocValuesField("i", iv.toLong()))
                    add(LuceneNumericDocValuesField("l", iv.toLong() * 100L))
                    add(LuceneFloatDocValuesField("f", fv))
                    add(LuceneDoubleDocValuesField("d", dv))
                    add(LuceneBinaryDocValuesField("b", BytesRef("bin_$id")))
                    add(LuceneSortedDocValuesField("s", BytesRef(tags[i].first())))
                    add(LuceneNumericDocValuesField("role", ev.toLong()))
                    for (t in tags[i]) add(LuceneSortedSetDocValuesField("ss", BytesRef(t)))
                    for (m in mInts[i]) {
                        add(LuceneSortedNumericDocValuesField("mi", m))
                        add(LuceneSortedNumericDocValuesField("ml", m * 10L))
                    }
                    for (mf in mFloats[i]) {
                        add(LuceneSortedNumericDocValuesField("mf", NumericUtils.floatToSortableInt(mf).toLong()))
                    }
                    for (md in mDoubles[i]) {
                        add(LuceneSortedNumericDocValuesField("md", NumericUtils.doubleToSortableLong(md)))
                    }
                }
                lw.addDocument(lDoc)
            }
            lw.commit()
            lw.deleteDocuments(LuceneTerm("id", "d1"))
            lw.commit()
        }

        IndexWriter(lDir, IndexWriterConfig(StandardAnalyzer()).setMergePolicy(NoMergePolicy.INSTANCE)).use { addDocs(it) }

        val kBaseLeaf = kIdx.asReader().leaves().single().reader
        val kFilteredLeaf = object : FilterLeafReader(kBaseLeaf) {
            override val numDocs: Int get() = 2
            override val liveDocs: Bits = object : Bits {
                override val length: Int get() = 3
                override fun get(index: Int): Boolean = index != 1
            }
        }
        val kReader = object : IndexReader() {
            private val ctx = LeafReaderContext(kFilteredLeaf, 0, 0)
            override fun leaves(): List<LeafReaderContext> = listOf(ctx)
            override fun doClose() {}
        }
        val kLeaf = kReader.leaves().single()
        val kSearcher = IndexSearcher(kReader)
        val kCtx = ValueSource.newContext(kSearcher)

        val lReader = DirectoryReader.open(lDir)
        val lLeaf = lReader.leaves().single()
        val lSearcher = LuceneIndexSearcher(lReader)
        val lCtx = LuceneValueSource.newContext(lSearcher)

        // Compare numeric/const/vector/bytes/enum/sorted-set ValueSources doc-by-doc
        val docIds = listOf(0, 1, 2)
        fun checkNumericPair(kVs: ValueSource, lVs: LuceneValueSource) {
            val kVals = kVs.getValues(kCtx, kLeaf)
            val lVals = lVs.getValues(lCtx, lLeaf)
            for (d in docIds) {
                assertEquals(lVals.exists(d), kVals.exists(d))
                assertEquals(lVals.doubleVal(d), kVals.doubleVal(d), 1e-6)
                assertEquals(lVals.floatVal(d), kVals.floatVal(d), 1e-6f)
                assertEquals(lVals.intVal(d), kVals.intVal(d))
                assertEquals(lVals.longVal(d), kVals.longVal(d))
            }
        }

        checkNumericPair(ConstValueSource(2.5f), LuceneConstValueSource(2.5f))
        checkNumericPair(DoubleConstValueSource(3.75), LuceneDoubleConstValueSource(3.75))
        checkNumericPair(IntFieldSource("i"), LuceneIntFieldSource("i"))
        checkNumericPair(LongFieldSource("l"), LuceneLongFieldSource("l"))
        checkNumericPair(FloatFieldSource("f"), LuceneFloatFieldSource("f"))
        checkNumericPair(DoubleFieldSource("d"), LuceneDoubleFieldSource("d"))
        checkNumericPair(MultiValuedIntFieldSource("mi", SortedNumericSelector.Min), LuceneMultiValuedIntFieldSource("mi", LuceneSortedNumericSelector.Type.MIN))
        checkNumericPair(MultiValuedIntFieldSource("mi", SortedNumericSelector.Max), LuceneMultiValuedIntFieldSource("mi", LuceneSortedNumericSelector.Type.MAX))
        checkNumericPair(MultiValuedLongFieldSource("ml", SortedNumericSelector.Min), LuceneMultiValuedLongFieldSource("ml", LuceneSortedNumericSelector.Type.MIN))
        checkNumericPair(MultiValuedLongFieldSource("ml", SortedNumericSelector.Max), LuceneMultiValuedLongFieldSource("ml", LuceneSortedNumericSelector.Type.MAX))
        checkNumericPair(MultiValuedFloatFieldSource("mf", SortedNumericSelector.Min), LuceneMultiValuedFloatFieldSource("mf", LuceneSortedNumericSelector.Type.MIN))
        checkNumericPair(MultiValuedFloatFieldSource("mf", SortedNumericSelector.Max), LuceneMultiValuedFloatFieldSource("mf", LuceneSortedNumericSelector.Type.MAX))
        checkNumericPair(MultiValuedDoubleFieldSource("md", SortedNumericSelector.Min), LuceneMultiValuedDoubleFieldSource("md", LuceneSortedNumericSelector.Type.MIN))
        checkNumericPair(MultiValuedDoubleFieldSource("md", SortedNumericSelector.Max), LuceneMultiValuedDoubleFieldSource("md", LuceneSortedNumericSelector.Type.MAX))

        // Literal & BytesRefFieldSource (binary + sorted) & EnumFieldSource & SortedSetFieldSource
        assertEquals(LuceneLiteralValueSource("abc").getValues(lCtx, lLeaf).strVal(0), LiteralValueSource("abc").getValues(kCtx, kLeaf).strVal(0))

        val kBin = BytesRefFieldSource("b").getValues(kCtx, kLeaf)
        val lBin = LuceneBytesRefFieldSource("b").getValues(lCtx, lLeaf)
        for (d in docIds) {
            assertEquals(lBin.strVal(d), kBin.strVal(d))
        }

        val kSortedTerms = object : DocTermsIndexDocValues(BytesRefFieldSource("s"), kLeaf, "s") {
            override fun toTerm(readableValue: String): String = readableValue
            override fun objectVal(doc: Int): Any? = strVal(doc)
        }
        val lSortedTerms = object : LuceneDocTermsIndexDocValues(LuceneBytesRefFieldSource("s"), lLeaf, "s") {
            override fun toTerm(readableValue: String): String = readableValue
            override fun objectVal(doc: Int): Any? = strVal(doc)
        }
        assertEquals(lSortedTerms.numOrd(), kSortedTerms.numOrd())
        for (d in docIds) {
            assertEquals(lSortedTerms.ordVal(d), kSortedTerms.ordVal(d))
            assertEquals(lSortedTerms.strVal(d), kSortedTerms.strVal(d))
        }

        val intToStr = mapOf(1 to "ONE", 2 to "TWO")
        val strToInt = mapOf("ONE" to 1, "TWO" to 2)
        val kEnum = EnumFieldSource("role", intToStr, strToInt).getValues(kCtx, kLeaf)
        val lEnum = LuceneEnumFieldSource("role", intToStr, strToInt).getValues(lCtx, lLeaf)
        for (d in docIds) {
            assertEquals(lEnum.intVal(d), kEnum.intVal(d))
            assertEquals(lEnum.strVal(d), kEnum.strVal(d))
        }

        for ((kSel, lSel) in listOf(
            SortedSetSelector.Min to LuceneSortedSetSelector.Type.MIN,
            SortedSetSelector.Max to LuceneSortedSetSelector.Type.MAX,
            SortedSetSelector.MiddleMin to LuceneSortedSetSelector.Type.MIDDLE_MIN,
            SortedSetSelector.MiddleMax to LuceneSortedSetSelector.Type.MIDDLE_MAX,
        )) {
            val kSs = SortedSetFieldSource("ss", kSel).getValues(kCtx, kLeaf)
            val lSs = LuceneSortedSetFieldSource("ss", lSel).getValues(lCtx, lLeaf)
            for (d in docIds) {
                assertEquals(lSs.strVal(d), kSs.strVal(d))
            }
        }

        // VectorValueSource
        val kVec = VectorValueSource(listOf(IntFieldSource("i"), FloatFieldSource("f"))).getValues(kCtx, kLeaf)
        val lVec = LuceneVectorValueSource(listOf(LuceneIntFieldSource("i"), LuceneFloatFieldSource("f"))).getValues(lCtx, lLeaf)
        for (d in docIds) {
            val ka = FloatArray(2)
            val la = FloatArray(2)
            kVec.floatVal(d, ka)
            lVec.floatVal(d, la)
            assertContentEquals(la, ka)
        }

        // FunctionQuery & FunctionRangeQuery against Lucene
        val kFq = kSearcher.search(FunctionQuery(IntFieldSource("i")), 10).scoreDocs.map { kSearcher.storedDocument(it.docId).get("id")!! to it.score.toFloat() }
        val lFq = lSearcher.search(LuceneFunctionQuery(LuceneIntFieldSource("i")), 10).scoreDocs.map { lSearcher.storedFields().document(it.doc).get("id") to it.score }
        assertEquals(lFq, kFq)

        val kFrq = kSearcher.search(FunctionRangeQuery(FloatFieldSource("f"), 0.0, 5.0), 10).scoreDocs.map { kSearcher.storedDocument(it.docId).get("id")!! }.toSet()
        val lFrq = lSearcher.search(LuceneFunctionRangeQuery(LuceneFloatFieldSource("f"), 0f, 5f, true, true), 10).scoreDocs.map { lSearcher.storedFields().document(it.doc).get("id") }.toSet()
        assertEquals(lFrq, kFrq)

        // IndexReaderFunctions parity on live/deleted/freq stats
        fun evalLuceneDvs(dvs: org.apache.lucene.search.DoubleValuesSource, doc: Int = 0): Double {
            val v = dvs.rewrite(lSearcher).getValues(lLeaf, null)
            v.advanceExact(doc)
            return v.doubleValue()
        }
        fun evalKuceneDvs(dvs: DoubleValuesSource, doc: Int = 0): Double =
            kSearcher.search(FunctionQuery(dvs), 10).scoreDocs.first { it.docId == doc }.score.toDouble()

        assertEquals(evalLuceneDvs(LuceneIndexReaderFunctions.docFreq(LuceneTerm("body", "lucene"))), evalKuceneDvs(IndexReaderFunctions.docFreq("body", "lucene")), 1e-6)
        assertEquals(evalLuceneDvs(LuceneIndexReaderFunctions.maxDoc()), evalKuceneDvs(IndexReaderFunctions.maxDoc()), 1e-6)
        assertEquals(evalLuceneDvs(LuceneIndexReaderFunctions.numDocs()), evalKuceneDvs(IndexReaderFunctions.numDocs()), 1e-6)
        assertEquals(evalLuceneDvs(LuceneIndexReaderFunctions.numDeletedDocs()), evalKuceneDvs(IndexReaderFunctions.numDeletedDocs()), 1e-6)
        assertEquals(evalLuceneDvs(LuceneIndexReaderFunctions.termFreq(LuceneTerm("body", "lucene")), 0), evalKuceneDvs(IndexReaderFunctions.termFreq("body", "lucene"), 0), 1e-6)
        assertEquals(evalLuceneDvs(LuceneIndexReaderFunctions.totalTermFreq(LuceneTerm("body", "lucene"))), evalKuceneDvs(IndexReaderFunctions.totalTermFreq("body", "lucene")), 1e-6)
        assertEquals(evalLuceneDvs(LuceneIndexReaderFunctions.sumDocFreq("body")), evalKuceneDvs(IndexReaderFunctions.sumDocFreq("body")), 1e-6)
        assertEquals(evalLuceneDvs(LuceneIndexReaderFunctions.docCount("body")), evalKuceneDvs(IndexReaderFunctions.docCount("body")), 1e-6)

        val lSttf = LuceneIndexReaderFunctions.sumTotalTermFreq("body").rewrite(lSearcher).getValues(lLeaf, null)
        lSttf.advanceExact(0)
        val kSttf = IndexReaderFunctions.sumTotalTermFreq("body") as LongValuesSource.SumTotalTermFreq
        assertEquals(lSttf.longValue(), kLeaf.reader.terms(kSttf.field)!!.sumTotalTermFreq())

        // Range scorer on IntDocValues
        val lRangeScorer = LuceneIntFieldSource("i").getValues(lCtx, lLeaf).getRangeScorer(lLeaf, "15", "35", true, true)
        val kRangeScorer = IntFieldSource("i").getValues(kCtx, kLeaf).getRangeScorer(kLeaf, "15", "35", true, true)
        val lRangeDocs = ArrayList<Int>()
        while (lRangeScorer.iterator().nextDoc() != LuceneDISI.NO_MORE_DOCS) lRangeDocs.add(lRangeScorer.docID())
        val kRangeDocs = ArrayList<Int>()
        while (kRangeScorer.iterator().nextDoc() != com.oddlyclever.kucene.store.index.DocIdSetIterator.NO_MORE_DOCS) kRangeDocs.add(kRangeScorer.docID())
        assertEquals(lRangeDocs, kRangeDocs)

        lReader.close()
        lDir.close()
    }
}
