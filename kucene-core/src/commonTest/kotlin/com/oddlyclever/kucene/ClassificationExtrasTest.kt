package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ClassificationExtrasTest {

    private fun sampleTrainingIndex(): InMemoryIndex = InMemoryIndex().apply {
        addDocument(
            Document(
                listOf(
                    TextField("text", "Important executive strategy meeting with board members", stored = true),
                    StringField("cat", "true", stored = true),
                    SortedDocValuesField("cat", "true"),
                ),
            ),
        )
        addDocument(
            Document(
                listOf(
                    TextField("text", "Important quarterly revenue strategy review today", stored = true),
                    StringField("cat", "true", stored = true),
                    SortedDocValuesField("cat", "true"),
                ),
            ),
        )
        addDocument(
            Document(
                listOf(
                    TextField("text", "Free spam coupon discount offer casino junk", stored = true),
                    StringField("cat", "false", stored = true),
                    SortedDocValuesField("cat", "false"),
                ),
            ),
        )
        addDocument(
            Document(
                listOf(
                    TextField("text", "Cheap lottery prize spam junk alert", stored = true),
                    StringField("cat", "false", stored = true),
                    SortedDocValuesField("cat", "false"),
                ),
            ),
        )
    }

    @Test
    fun booleanPerceptronClassifierAssignsPositiveAndNegativeClasses() {
        val index = sampleTrainingIndex()
        val clf = BooleanPerceptronClassifier(
            indexReader = index.asReader(),
            analyzer = StandardAnalyzer,
            batchSize = 1,
            classFieldName = "cat",
            textFieldName = "text",
        )
        val pos = clf.assignClass("important executive quarterly revenue strategy review today")
        val neg = clf.assignClass("cheap free lottery prize coupon casino spam discount junk alert")
        assertEquals(true, pos.assignedClass)
        assertEquals(false, neg.assignedClass)
        assertTrue(pos.score in 0.0..1.0)
        assertTrue(neg.score in 0.0..1.0)
        assertTrue(clf.getClasses("important").isEmpty())
    }

    @Test
    fun kNearestFuzzyClassifierAndNearestFuzzyQueryHandleMisspellings() {
        val index = InMemoryIndex().apply {
            addDocument(Document(listOf(TextField("body", "lucene search engine indexing", stored = true), StringField("topic", "search", stored = true))))
            addDocument(Document(listOf(TextField("body", "inverted index posting lists", stored = true), StringField("topic", "search", stored = true))))
            addDocument(Document(listOf(TextField("body", "chocolate espresso cake baking", stored = true), StringField("topic", "cooking", stored = true))))
            addDocument(Document(listOf(TextField("body", "pasta sauce basil simmering", stored = true), StringField("topic", "cooking", stored = true))))
        }
        val reader = index.asReader()

        val nfq = NearestFuzzyQuery(StandardAnalyzer).apply {
            addTerms("serch engin", "body")
        }
        val hits = IndexSearcher(reader).search(nfq.rewrite(reader), 10)
        assertTrue(hits.totalHits >= 1)

        val clf = KNearestFuzzyClassifier(
            reader,
            null,
            StandardAnalyzer,
            null,
            3,
            "topic",
            "body",
        )
        val exact = clf.assignClass("lucene search indexing")
        val fuzzy = clf.assignClass("choclate espreso") // 1-edit misspellings with 2-char prefixes
        assertNotNull(exact)
        assertNotNull(fuzzy)
        assertEquals("search", exact.assignedClass)
        assertEquals("cooking", fuzzy.assignedClass)
        assertTrue(clf.getClasses("choclate", 1).size == 1)
    }

    @Test
    fun datasetSplitterSplitsStratifiedIntoTrainingTestAndCv() {
        val index = InMemoryIndex().apply {
            repeat(6) { i ->
                addDocument(
                    Document(
                        listOf(
                            TextField("text", "alpha doc $i", stored = true),
                            TextField("extra", "ignore $i", stored = true),
                            StringField("label", "A", stored = true),
                            SortedDocValuesField("label", "A"),
                        ),
                    ),
                )
            }
            repeat(4) { i ->
                addDocument(
                    Document(
                        listOf(
                            TextField("text", "beta doc $i", stored = true),
                            TextField("extra", "ignore $i", stored = true),
                            StringField("label", "B", stored = true),
                            SortedDocValuesField("label", "B"),
                        ),
                    ),
                )
            }
        }
        val reader = index.asReader()
        val splitter = DatasetSplitter(testRatio = 0.25, crossValidationRatio = 0.25)
        val split = splitter.split(reader, classFieldName = "label", fieldNames = listOf("text", "label"))
        assertEquals(10, split.training.size + split.test.size + split.crossValidation.size)
        assertTrue(split.test.isNotEmpty())
        assertTrue(split.crossValidation.isNotEmpty())
        assertTrue(split.training.all { doc -> doc.fields.none { it.name == "extra" } })

        val tr = InMemoryIndex()
        val te = InMemoryIndex()
        val cv = InMemoryIndex()
        splitter.split(reader, tr, te, cv, classFieldName = "label")
        assertEquals(split.training.size, tr.asReader().numDocs)
        assertEquals(split.test.size, te.asReader().numDocs)
        assertEquals(split.crossValidation.size, cv.asReader().numDocs)

        assertFailsWith<IllegalArgumentException> { DatasetSplitter(0.7, 0.4) }
    }
}
