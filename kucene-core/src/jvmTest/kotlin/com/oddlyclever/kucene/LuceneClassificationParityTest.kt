package com.oddlyclever.kucene

import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.classification.BM25NBClassifier as LuceneBM25NBClassifier
import org.apache.lucene.classification.CachingNaiveBayesClassifier as LuceneCachingNaiveBayesClassifier
import org.apache.lucene.classification.ClassificationResult as LuceneClassificationResult
import org.apache.lucene.classification.KNearestNeighborClassifier as LuceneKNearestNeighborClassifier
import org.apache.lucene.classification.SimpleNaiveBayesClassifier as LuceneSimpleNaiveBayesClassifier
import org.apache.lucene.classification.document.KNearestNeighborDocumentClassifier as LuceneKNearestNeighborDocumentClassifier
import org.apache.lucene.classification.document.SimpleNaiveBayesDocumentClassifier as LuceneSimpleNaiveBayesDocumentClassifier
import org.apache.lucene.classification.utils.ConfusionMatrixGenerator as LuceneConfusionMatrixGenerator
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.similarities.ClassicSimilarity as LuceneClassicSimilarity
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LuceneClassificationParityTest {
    private fun assertResultListParity(
        kResults: List<ClassificationResult<String>>,
        lResults: List<LuceneClassificationResult<BytesRef>>,
        tolerance: Double = 1e-5,
    ) {
        assertEquals(lResults.size, kResults.size)
        for (i in lResults.indices) {
            assertEquals(lResults[i].assignedClass().utf8ToString(), kResults[i].assignedClass)
            assertEquals(lResults[i].score(), kResults[i].score, tolerance)
        }
    }

    @Test
    fun classifiersAndConfusionMatrixMatchLucene106() {
        val trainingDocs = listOf(
            listOf("technology", "en", "Compiler Design", "kotlin jvm bytecode compiler optimization multiplatform"),
            listOf("technology", "en", "Search Index", "inverted index postings search query parser bm25"),
            listOf("technology", "fr", "Moteur Recherche", "kotlin code index moteur recherche"),
            listOf("politics", "en", "Parliament Vote", "senate election vote parliament debate policy"),
            listOf("politics", "en", "Budget Policy", "senate budget legislation policy committee tax"),
            listOf("politics", "en", "Civic Reform", "civic vote reform policy senate debate"),
            listOf("sports", "en", "Stadium Final", "championship tournament stadium goal team match"),
            listOf("sports", "en", "League Match", "league coach match goal stadium season"),
        )

        val kIndex = InMemoryIndex()
        val lDir = ByteBuffersDirectory()
        val lAnalyzer = LuceneStandardAnalyzer(CharArraySet.EMPTY_SET)

        lAnalyzer.use { analyzer ->
            IndexWriter(lDir, IndexWriterConfig(analyzer)).use { writer ->
                for ((cat, lang, title, body) in trainingDocs) {
                    kIndex.addDocument(
                        Document.of(
                            StringField("category", cat, stored = true),
                            StringField("lang", lang, stored = true),
                            TextField("title", title, stored = true),
                            TextField("body", body, stored = true),
                        ),
                    )
                    val lDoc = LuceneDocument()
                    lDoc.add(LuceneStringField("category", cat, LuceneField.Store.YES))
                    lDoc.add(LuceneStringField("lang", lang, LuceneField.Store.YES))
                    lDoc.add(LuceneTextField("title", title, LuceneField.Store.YES))
                    lDoc.add(LuceneTextField("body", body, LuceneField.Store.YES))
                    writer.addDocument(lDoc)
                }
                writer.commit()
            }

            DirectoryReader.open(lDir).use { lReader ->
                kIndex.asReader().use { kReader ->
                    val queries = listOf(
                        "kotlin compiler bytecode search",
                        "senate vote budget policy",
                        "stadium goal tournament match",
                    )

                    // 1. SimpleNaiveBayesClassifier (unfiltered & filtered)
                    val kSnb = SimpleNaiveBayesClassifier(kReader, StandardAnalyzer, null, "category", "body")
                    val lSnb = LuceneSimpleNaiveBayesClassifier(lReader, analyzer, null, "category", "body")
                    for (q in queries) {
                        assertResultListParity(kSnb.getClasses(q), lSnb.getClasses(q))
                    }

                    val kSnbFiltered = SimpleNaiveBayesClassifier(
                        kReader,
                        StandardAnalyzer,
                        TermQuery("lang", "en"),
                        "category",
                        "title",
                        "body",
                    )
                    val lSnbFiltered = LuceneSimpleNaiveBayesClassifier(
                        lReader,
                        analyzer,
                        LuceneTermQuery(LuceneTerm("lang", "en")),
                        "category",
                        "title",
                        "body",
                    )
                    for (q in queries) {
                        assertResultListParity(kSnbFiltered.getClasses(q), lSnbFiltered.getClasses(q))
                    }

                    // 2. CachingNaiveBayesClassifier
                    val kCnb = CachingNaiveBayesClassifier(kReader, StandardAnalyzer, null, "category", "body")
                    val lCnb = LuceneCachingNaiveBayesClassifier(lReader, analyzer, null, "category", "body")
                    for (q in queries) {
                        assertResultListParity(kCnb.getClasses(q), lCnb.getClasses(q))
                    }
                    kCnb.reInitCache(1, false)
                    lCnb.reInitCache(1, false)
                    for (q in queries) {
                        assertResultListParity(kCnb.getClasses(q), lCnb.getClasses(q))
                    }

                    // 3. BM25NBClassifier
                    val kBm25 = BM25NBClassifier(kReader, StandardAnalyzer, null, "category", "body")
                    val lBm25 = LuceneBM25NBClassifier(lReader, analyzer, null, "category", "body")
                    for (q in queries) {
                        assertResultListParity(kBm25.getClasses(q), lBm25.getClasses(q), tolerance = 1e-4)
                    }

                    val kBm25Filtered = BM25NBClassifier(
                        kReader,
                        StandardAnalyzer,
                        TermQuery("lang", "en"),
                        "category",
                        "title",
                        "body",
                    )
                    val lBm25Filtered = LuceneBM25NBClassifier(
                        lReader,
                        analyzer,
                        LuceneTermQuery(LuceneTerm("lang", "en")),
                        "category",
                        "title",
                        "body",
                    )
                    for (q in queries) {
                        assertResultListParity(kBm25Filtered.getClasses(q), lBm25Filtered.getClasses(q), tolerance = 1e-4)
                    }

                    // 4. KNearestNeighborClassifier (BM25 + ClassicSimilarity + field^boost + k)
                    val kKnn = KNearestNeighborClassifier(
                        kReader,
                        null,
                        StandardAnalyzer,
                        null,
                        3,
                        1,
                        1,
                        "category",
                        "title^3",
                        "body",
                    )
                    val lKnn = LuceneKNearestNeighborClassifier(
                        lReader,
                        null,
                        analyzer,
                        null,
                        3,
                        1,
                        1,
                        "category",
                        "title^3",
                        "body",
                    )
                    for (q in queries) {
                        assertResultListParity(kKnn.getClasses(q), lKnn.getClasses(q), tolerance = 1e-4)
                    }

                    val kKnnClassic = KNearestNeighborClassifier(
                        kReader,
                        ClassicSimilarity(),
                        StandardAnalyzer,
                        TermQuery("lang", "en"),
                        4,
                        1,
                        1,
                        "category",
                        "body",
                    )
                    val lKnnClassic = LuceneKNearestNeighborClassifier(
                        lReader,
                        LuceneClassicSimilarity(),
                        analyzer,
                        LuceneTermQuery(LuceneTerm("lang", "en")),
                        4,
                        1,
                        1,
                        "category",
                        "body",
                    )
                    for (q in queries) {
                        assertResultListParity(kKnnClassic.getClasses(q), lKnnClassic.getClasses(q), tolerance = 1e-4)
                    }

                    // 5. Document classifiers
                    val kFieldAnalyzers = mapOf("title" to StandardAnalyzer, "body" to StandardAnalyzer)
                    val lFieldAnalyzers = mapOf("title" to analyzer, "body" to analyzer)
                    val kSeed = Document.of(
                        TextField("title", "Search Engine", stored = true),
                        TextField("body", "inverted index postings query", stored = true),
                    )
                    val lSeed = LuceneDocument().apply {
                        add(LuceneTextField("title", "Search Engine", LuceneField.Store.YES))
                        add(LuceneTextField("body", "inverted index postings query", LuceneField.Store.YES))
                    }

                    val kNbDoc = SimpleNaiveBayesDocumentClassifier(
                        kReader,
                        null,
                        "category",
                        kFieldAnalyzers,
                        "title^5",
                        "body",
                    )
                    val lNbDoc = LuceneSimpleNaiveBayesDocumentClassifier(
                        lReader,
                        null,
                        "category",
                        lFieldAnalyzers,
                        "title^5",
                        "body",
                    )
                    assertResultListParity(kNbDoc.getClasses(kSeed), lNbDoc.getClasses(lSeed))

                    val kKnnDoc = KNearestNeighborDocumentClassifier(
                        kReader,
                        null,
                        null,
                        3,
                        1,
                        1,
                        "category",
                        kFieldAnalyzers,
                        "title^5",
                        "body",
                    )
                    val lKnnDoc = LuceneKNearestNeighborDocumentClassifier(
                        lReader,
                        null,
                        null,
                        3,
                        1,
                        1,
                        "category",
                        lFieldAnalyzers,
                        "title^5",
                        "body",
                    )
                    assertResultListParity(kKnnDoc.getClasses(kSeed), lKnnDoc.getClasses(lSeed), tolerance = 1e-4)

                    // 6. ConfusionMatrixGenerator
                    val kCm = ConfusionMatrixGenerator.getConfusionMatrix(kReader, kSnb, "category", "body")
                    val lCm = LuceneConfusionMatrixGenerator.getConfusionMatrix(lReader, lSnb, "category", "body", 5_000)
                    assertEquals(lCm.numberOfEvaluatedDocs, kCm.numberOfEvaluatedDocs)
                    assertEquals(lCm.linearizedMatrix, kCm.linearizedMatrix)
                    assertEquals(lCm.accuracy, kCm.getAccuracy(), 1e-9)
                    assertEquals(lCm.precision, kCm.getPrecision(), 1e-9)
                    assertEquals(lCm.recall, kCm.getRecall(), 1e-9)
                    assertEquals(lCm.f1Measure, kCm.getF1Measure(), 1e-9)
                    for (klass in listOf("technology", "politics", "sports")) {
                        assertEquals(lCm.getPrecision(klass), kCm.getPrecision(klass), 1e-9)
                        assertEquals(lCm.getRecall(klass), kCm.getRecall(klass), 1e-9)
                        assertEquals(lCm.getF1Measure(klass), kCm.getF1Measure(klass), 1e-9)
                        assertNotNull(kCm.linearizedMatrix[klass])
                    }
                }
            }
        }
    }
}
