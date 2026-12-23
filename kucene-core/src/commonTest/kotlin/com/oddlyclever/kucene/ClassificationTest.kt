package com.oddlyclever.kucene

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClassificationTest {
    private fun buildCorpus(): InMemoryIndex {
        val index = InMemoryIndex()
        val docs = listOf(
            Triple("technology", "en", Pair("Compiler Optimization", "kotlin jvm compiler bytecode wasm multiplatform")),
            Triple("technology", "en", Pair("Search Engine", "inverted index postings bm25 search query parser")),
            Triple("technology", "fr", Pair("Recherche Rapide", "moteur index recherche kotlin code")),
            Triple("politics", "en", Pair("Election Debate", "parliament election vote senate debate policy")),
            Triple("politics", "en", Pair("Budget Legislation", "senate legislation tax budget policy committee")),
            Triple("sports", "en", Pair("Championship Final", "championship tournament stadium goal team match")),
            Triple("sports", "en", Pair("League Season", "league coach match goal stadium season")),
        )
        for ((cat, lang, text) in docs) {
            index.addDocument(
                Document.of(
                    StringField("category", cat, stored = true),
                    StringField("lang", lang, stored = true),
                    TextField("title", text.first, stored = true),
                    TextField("body", text.second, stored = true),
                ),
            )
        }
        return index
    }

    @Test
    fun naiveBayesCachingAndBm25ClassifyAndFilterProperly() {
        val index = buildCorpus()
        index.asReader().use { reader ->
            val snb = SimpleNaiveBayesClassifier(reader, StandardAnalyzer, null, "category", "body")
            val tech = assertNotNull(snb.assignClass("compiler bytecode search postings"))
            assertEquals("technology", tech.assignedClass)
            val classes = snb.getClasses("senate budget legislation")
            assertEquals("politics", classes.first().assignedClass)
            assertEquals(3, classes.size)
            assertEquals(1.0, classes.sumOf { it.score }, 1e-9)
            assertEquals(2, snb.getClasses("senate budget legislation", max = 2).size)

            val filteredSnb = SimpleNaiveBayesClassifier(
                reader,
                StandardAnalyzer,
                TermQuery("lang", "en"),
                "category",
                "title",
                "body",
            )
            assertEquals("sports", assertNotNull(filteredSnb.assignClass("stadium goal match")).assignedClass)

            val cnb = CachingNaiveBayesClassifier(reader, StandardAnalyzer, null, "category", "body")
            assertEquals("politics", assertNotNull(cnb.assignClass("senate vote policy")).assignedClass)
            cnb.reInitCache(minTermOccurrenceInCache = 1, justCachedTerms = false)
            assertEquals("technology", assertNotNull(cnb.assignClass("kotlin compiler search")).assignedClass)
            cnb.reInitCache(minTermOccurrenceInCache = 1, justCachedTerms = true)
            assertTrue(cnb.getClasses("stadium goal match").isNotEmpty())

            val bm25Nb = BM25NBClassifier(reader, StandardAnalyzer, null, "category", "body")
            val bm25Sports = assertNotNull(bm25Nb.assignClass("tournament stadium goal match"))
            assertEquals("sports", bm25Sports.assignedClass)
            assertEquals(1.0, bm25Nb.getClasses("tournament stadium goal match").sumOf { it.score }, 1e-9)
        }
    }

    @Test
    fun emptyIndexReturnsNullAndEmptyLists() {
        val emptyIndex = InMemoryIndex()
        emptyIndex.asReader().use { reader ->
            val snb = SimpleNaiveBayesClassifier(reader, StandardAnalyzer, null, "category", "body")
            assertNull(snb.assignClass("kotlin search"))
            assertTrue(snb.getClasses("kotlin search").isEmpty())

            val bm25Nb = BM25NBClassifier(reader, StandardAnalyzer, null, "category", "body")
            assertNull(bm25Nb.assignClass("kotlin search"))
            assertTrue(bm25Nb.getClasses("kotlin search").isEmpty())

            val knn = KNearestNeighborClassifier(
                reader = reader,
                k = 3,
                minDocsFreq = 1,
                minTermFreq = 1,
                classFieldName = "category",
                textFieldNames = arrayOf("body"),
            )
            assertNull(knn.assignClass("kotlin search"))
            assertTrue(knn.getClasses("kotlin search").isEmpty())
        }
    }

    @Test
    fun knnAndDocumentClassifiersAndConfusionMatrixWork() {
        val index = buildCorpus()
        // Add a multi-valued class document to test multi-label counting
        index.addDocument(
            Document.of(
                StringField("category", "sports", stored = true),
                StringField("category", "technology", stored = true),
                StringField("lang", "en", stored = true),
                TextField("title", "Analytics", stored = true),
                TextField("body", "stadium telemetry sensor analytics goal", stored = true),
            ),
        )

        index.asReader().use { reader ->
            val knn = KNearestNeighborClassifier(
                reader = reader,
                similarity = ClassicSimilarity(),
                analyzer = StandardAnalyzer,
                query = TermQuery("lang", "en"),
                k = 5,
                minDocsFreq = 1,
                minTermFreq = 1,
                classFieldName = "category",
                textFieldNames = arrayOf("title^3", "body"),
            )
            val knnRes = assertNotNull(knn.assignClass("compiler bytecode kotlin"))
            assertEquals("technology", knnRes.assignedClass)
            assertTrue(knnRes.score > 0.0)
            assertEquals("politics", assertNotNull(knn.assignClass("senate election policy")).assignedClass)

            val fieldAnalyzers = mapOf("title" to StandardAnalyzer, "body" to StandardAnalyzer)
            val nbDoc = SimpleNaiveBayesDocumentClassifier(
                reader = reader,
                query = null,
                classFieldName = "category",
                fieldToAnalyzer = fieldAnalyzers,
                textFieldNames = arrayOf("title^5", "body"),
            )
            val testDoc = Document.of(
                TextField("title", "Championship Final"),
                TextField("body", "stadium tournament match"),
            )
            assertEquals("sports", assertNotNull(nbDoc.assignClass(testDoc)).assignedClass)
            assertEquals(2, nbDoc.getClasses(testDoc, max = 2).size)

            val knnDoc = KNearestNeighborDocumentClassifier(
                reader = reader,
                similarity = BM25Similarity(),
                query = null,
                k = 3,
                minDocsFreq = 1,
                minTermFreq = 1,
                classFieldName = "category",
                fieldToAnalyzer = fieldAnalyzers,
                textFieldNames = arrayOf("title^5", "body"),
            )
            assertEquals("sports", assertNotNull(knnDoc.assignClass(testDoc)).assignedClass)

            val snbForCm = SimpleNaiveBayesClassifier(reader, StandardAnalyzer, null, "category", "body")
            val cm = ConfusionMatrixGenerator.getConfusionMatrix(
                reader = reader,
                classifier = snbForCm,
                classFieldName = "category",
                textFieldName = "body",
            )
            assertEquals(8, cm.numberOfEvaluatedDocs)
            assertTrue(cm.getAvgClassificationTime() >= 0.0)
            assertTrue(cm.getAccuracy() > 0.5)
            assertTrue(cm.getPrecision("technology") > 0.5)
            assertTrue(cm.getRecall("politics") > 0.5)
            assertTrue(cm.getF1Measure() > 0.5)
            assertTrue(abs(cm.getF1Measure("sports") -
                (2.0 * cm.getPrecision("sports") * cm.getRecall("sports") /
                    (cm.getPrecision("sports") + cm.getRecall("sports")))) < 1e-12)
        }
    }
}
