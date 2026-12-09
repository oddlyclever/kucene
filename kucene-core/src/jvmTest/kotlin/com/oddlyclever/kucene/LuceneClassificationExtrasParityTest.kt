package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.classification.BooleanPerceptronClassifier as LucenePerceptron
import org.apache.lucene.classification.KNearestFuzzyClassifier as LuceneKNearestFuzzy
import org.apache.lucene.classification.utils.DatasetSplitter as LuceneDatasetSplitter
import org.apache.lucene.classification.utils.DocToDoubleVectorUtils as LDocToDoubleVectorUtils
import org.apache.lucene.index.Terms as LuceneTerms
import org.apache.lucene.index.TermsEnum.SeekStatus as LSeekStatus
import kotlin.test.assertContentEquals
import org.apache.lucene.document.Document as LuceneDoc
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.FieldType
import org.apache.lucene.document.SortedDocValuesField as LuceneSortedDocValuesField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneClassificationExtrasParityTest {
    @Test
    fun booleanPerceptronKNearestFuzzyAndDatasetSplitterMatchLucene10() {
        val luceneDir = ByteBuffersDirectory()
        val kIndex = InMemoryIndex(StandardAnalyzer)

        val tvType = FieldType(LuceneTextField.TYPE_STORED).apply {
            setStoreTermVectors(true)
            freeze()
        }

        val docs = listOf(
            "important board meeting quarterly revenue" to "true",
            "executive board budget strategy" to "true",
            "executive quarterly earnings forecast" to "true",
            "cheap spam discount coupon" to "false",
            "free lottery spam alert" to "false",
            "junk casino offer spam" to "false",
        )

        IndexWriter(luceneDir, IndexWriterConfig(LuceneStandardAnalyzer())).use { w ->
            for ((text, label) in docs) {
                w.addDocument(
                    LuceneDoc().apply {
                        add(LuceneField("text", text, tvType))
                        add(LuceneStringField("cat", label, LuceneField.Store.YES))
                        add(LuceneSortedDocValuesField("cat", BytesRef(label)))
                    },
                )
                kIndex.addDocument(
                    Document(
                        listOf(
                            TextField("text", text, stored = true),
                            StringField("cat", label, stored = true),
                            SortedDocValuesField("cat", label),
                        ),
                    ),
                )
            }
            w.commit()
        }

        DirectoryReader.open(luceneDir).use { lr ->
            val kr = kIndex.asReader()

            // 1. BooleanPerceptronClassifier parity
            val lPerceptron = LucenePerceptron(lr, LuceneStandardAnalyzer(), null, 1, null, "cat", "text")
            val kPerceptron = BooleanPerceptronClassifier(kr, StandardAnalyzer, null, 1, null, "cat", "text")
            for (sample in listOf("board quarterly revenue", "casino spam discount", "executive meeting")) {
                val lp = lPerceptron.assignClass(sample)
                val kp = kPerceptron.assignClass(sample)
                assertEquals(lp.assignedClass(), kp.assignedClass, "perceptron class for '$sample'")
                assertTrue(abs(lp.score() - kp.score) < 1e-6, "perceptron score for '$sample': ${lp.score()} vs ${kp.score}")
            }

            // 2. KNearestFuzzyClassifier parity
            val lFuzzy = LuceneKNearestFuzzy(lr, null, LuceneStandardAnalyzer(), null, 3, "cat", "text")
            val kFuzzy = KNearestFuzzyClassifier(kr, null, StandardAnalyzer, null, 3, "cat", "text")
            for (sample in listOf("quartely reveneu", "casno discout")) {
                val lf = lFuzzy.assignClass(sample)
                val kf = kFuzzy.assignClass(sample)
                assertEquals(lf.assignedClass().utf8ToString(), kf?.assignedClass, "fuzzy class for '$sample'")
            }

            // 3. DocToDoubleVectorUtils exact local-frequency dense/sparse vector parity (before DatasetSplitter closes lr)
            fun bridgeTerms(lt: LuceneTerms): Terms = object : Terms() {
                override fun size(): Long = lt.size()
                override fun docCount(): Int = lt.docCount
                override fun sumTotalTermFreq(): Long = lt.sumTotalTermFreq
                override fun iterator(): TermsEnum {
                    val te = lt.iterator()
                    return object : TermsEnum() {
                        override fun next(): String? = te.next()?.utf8ToString()
                        override fun seekCeil(term: String): SeekStatus = when (te.seekCeil(BytesRef(term))) {
                            LSeekStatus.FOUND -> SeekStatus.FOUND
                            LSeekStatus.NOT_FOUND -> SeekStatus.NOT_FOUND
                            LSeekStatus.END -> SeekStatus.END
                        }
                        override fun term(): String = te.term().utf8ToString()
                        override fun docFreq(): Int = te.docFreq()
                        override fun totalTermFreq(): Long = te.totalTermFreq()
                        override fun postings(flags: Int): PostingsEnum = object : PostingsEnum() {
                            override fun docID(): Int = DocIdSetIterator.NO_MORE_DOCS
                            override fun nextDoc(): Int = DocIdSetIterator.NO_MORE_DOCS
                            override fun advance(target: Int): Int = DocIdSetIterator.NO_MORE_DOCS
                            override fun cost(): Long = 0L
                            override fun freq(): Int = 0
                            override fun nextPosition(): Int = -1
                            override fun startOffset(): Int = -1
                            override fun endOffset(): Int = -1
                        }
                    }
                }
            }
            val lDocTerms = lr.termVectors().get(0, "text")!!
            val lFieldTerms = lr.leaves().first().reader().terms("text")!!
            val lDense = LDocToDoubleVectorUtils.toDenseLocalFreqDoubleArray(lDocTerms)
            val lSparse = LDocToDoubleVectorUtils.toSparseLocalFreqDoubleArray(lDocTerms, lFieldTerms)
            val kDense = DocToDoubleVectorUtils.toDenseLocalFreqDoubleArray(bridgeTerms(lDocTerms))!!
            val kSparse = DocToDoubleVectorUtils.toSparseLocalFreqDoubleArray(bridgeTerms(lDocTerms), bridgeTerms(lFieldTerms))!!
            assertContentEquals(DoubleArray(lDense.size) { lDense[it] }, kDense)
            assertContentEquals(DoubleArray(lSparse.size) { lSparse[it] }, kSparse)

            // 4. DatasetSplitter exact split counts parity
            val lTrain = ByteBuffersDirectory()
            val lTest = ByteBuffersDirectory()
            val lCv = ByteBuffersDirectory()
            LuceneDatasetSplitter(0.2, 0.2).split(
                lr,
                lTrain,
                lTest,
                lCv,
                LuceneStandardAnalyzer(),
                false,
                "cat",
                "text",
                "cat",
            )
            val lTrainCount = DirectoryReader.open(lTrain).use { it.numDocs() }
            val lTestCount = DirectoryReader.open(lTest).use { it.numDocs() }
            val lCvCount = DirectoryReader.open(lCv).use { it.numDocs() }

            val kSplit = DatasetSplitter(0.2, 0.2).split(kr, "cat", listOf("text", "cat"))
            assertEquals(lTrainCount, kSplit.training.size)
            assertEquals(lTestCount, kSplit.test.size)
            assertEquals(lCvCount, kSplit.crossValidation.size)
        }
    }
}
