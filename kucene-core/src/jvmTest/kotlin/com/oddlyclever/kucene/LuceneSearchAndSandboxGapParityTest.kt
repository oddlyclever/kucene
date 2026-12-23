package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.automaton.ByteRunAutomaton
import com.oddlyclever.kucene.store.automaton.CharacterRunAutomaton
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.DoubleDocValuesField as LuceneDoubleDocValuesField
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.NumericDocValuesField as LuceneNumericDocValuesField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.FieldExistsQuery as LuceneFieldExistsQuery
import org.apache.lucene.search.FuzzyQuery as LuceneFuzzyQuery
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.PrefixQuery as LucenePrefixQuery
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.TermRangeQuery as LuceneTermRangeQuery
import org.apache.lucene.search.TopFieldCollector as LuceneTopFieldCollector
import org.apache.lucene.search.TopFieldCollectorManager as LuceneTopFieldCollectorManager
import org.apache.lucene.search.WildcardQuery as LuceneWildcardQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.automaton.ByteRunAutomaton as LuceneByteRunAutomaton
import org.apache.lucene.util.automaton.CharacterRunAutomaton as LuceneCharacterRunAutomaton
import org.apache.lucene.util.automaton.Operations as LuceneOperations

class LuceneSearchAndSandboxGapParityTest {
    @Test
    fun automataHelpersMatchLucene106() {
        val prefixInputs = listOf("alpha", "al", "alphabetic", "beta", "")
        val kPrefix = ByteRunAutomaton(PrefixQuery.toAutomaton("al".encodeToByteArray()))
        val lPrefix = LuceneByteRunAutomaton(LucenePrefixQuery.toAutomaton(BytesRef("al")))
        for (s in prefixInputs) {
            val b = s.toByteArray()
            assertEquals(lPrefix.run(b, 0, b.size), kPrefix.run(b), "prefix mismatch on '$s'")
        }

        val wildcardInputs = listOf("fox", "f__x", "fix", "f*x", "fx", "foo_x*")
        val kWild = CharacterRunAutomaton(WildcardQuery.toAutomaton(QueryTerm("body", "f**?x\\*")))
        val lWild = LuceneCharacterRunAutomaton(
            LuceneWildcardQuery.toAutomaton(Term("body", "f**?x\\*"), LuceneOperations.DEFAULT_DETERMINIZE_WORK_LIMIT),
        )
        for (s in wildcardInputs) {
            assertEquals(lWild.run(s), kWild.run(s), "wildcard mismatch on '$s'")
        }

        val rangeInputs = listOf("a", "alpha", "beta", "delta", "epsilon")
        val kRange = ByteRunAutomaton(TermRangeQuery.toAutomaton("alpha", "delta", includeLower = true, includeUpper = false))
        val lRange = LuceneByteRunAutomaton(
            LuceneTermRangeQuery.toAutomaton(BytesRef("alpha"), BytesRef("delta"), true, false),
        )
        for (s in rangeInputs) {
            val b = s.toByteArray()
            assertEquals(lRange.run(b, 0, b.size), kRange.run(b), "range mismatch on '$s'")
        }

        val fuzzyInputs = listOf("lucene", "lucne", "lucen", "xucene", "apache", "lucenes")
        val kFuzzy = FuzzyQuery("body", "lucene", maxEdits = 1, prefixLength = 1, transpositions = true).getAutomata()
        val lFuzzy = LuceneFuzzyQuery.getFuzzyAutomaton("lucene", 1, 1, true)
        for (s in fuzzyInputs) {
            val b = s.toByteArray()
            assertEquals(
                lFuzzy.runAutomaton.run(b, 0, b.size),
                kFuzzy.runAutomaton!!.run(b),
                "fuzzy mismatch on '$s'",
            )
        }
    }

    @Test
    fun populateScoresAndIteratorsMatchLucene106() {
        val docs = listOf(
            Triple("0", "quick brown fox", 10.0),
            Triple("1", "brown fox jumps", 30.0),
            Triple("2", "quick quick fox", 20.0),
        )
        val kIndex = InMemoryIndex()
        docs.forEach { (id, body, scoreD) ->
            kIndex.addDocument(
                Document.of(
                    StringField("id", id),
                    TextField("body", body),
                    NumericDocValuesField("weight", scoreD.toLong()),
                    DoubleDocValuesField("sortd", scoreD),
                ),
            )
        }

        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { analyzer ->
                IndexWriter(dir, IndexWriterConfig(analyzer)).use { writer ->
                    docs.forEach { (id, body, scoreD) ->
                        val doc = LuceneDocument()
                        doc.add(LuceneStringField("id", id, LuceneField.Store.YES))
                        doc.add(LuceneTextField("body", body, LuceneField.Store.NO))
                        doc.add(LuceneNumericDocValuesField("weight", scoreD.toLong()))
                        doc.add(LuceneDoubleDocValuesField("sortd", scoreD))
                        writer.addDocument(doc)
                    }
                    writer.commit()
                }

                DirectoryReader.open(dir).use { lReader ->
                    val kReader = kIndex.asReader()
                    val lSearcher = LuceneIndexSearcher(lReader)
                    val kSearcher = IndexSearcher(kReader)

                    val kQuery = PhraseQuery.Builder().setSlop(1).setMaxTerms(4).add("body", "quick").add("body", "fox").build()
                    val lQuery = LucenePhraseQuery.Builder().setSlop(1).add(Term("body", "quick")).add(Term("body", "fox")).build()

                    val kSort = Sort.of(SortField.DoubleField("sortd", reverse = true))
                    val lSort = LuceneSort(LuceneSortField("sortd", LuceneSortField.Type.DOUBLE, true))

                    val kTop = kSearcher.searchFieldDocs(kQuery, 10, kSort)
                    val lTop = lSearcher.search(lQuery, LuceneTopFieldCollectorManager(lSort, 10, null, Int.MAX_VALUE))
                    LuceneTopFieldCollector.populateScores(lTop.scoreDocs, lSearcher, lQuery)
                    val kScores = Array(kTop.fieldDocs.size) { i -> ScoreDoc(kTop.fieldDocs[i].docId, Float.NaN) }
                    TopFieldCollector.populateScores(kScores, kSearcher, kQuery)

                    assertEquals(lTop.scoreDocs.size, kScores.size)
                    for (i in kScores.indices) {
                        assertEquals(lTop.scoreDocs[i].doc, kScores[i].docId)
                        assertTrue(abs(lTop.scoreDocs[i].score - kScores[i].score) < 1e-5f)
                    }

                    val kBq = BooleanQuery(listOf(BooleanClause(TermQuery("body", "quick"), Occur.Should)))
                    val lBq = LuceneBooleanQuery.Builder()
                        .add(LuceneTermQuery(Term("body", "quick")), LuceneBooleanClause.Occur.SHOULD)
                        .build()
                    assertEquals(lBq.clauses().size, kBq.toList().size)

                    val kIt = FieldExistsQuery.getDocValuesDocIdSetIterator("weight", kReader.leaves().single().reader)!!
                    val lIt = LuceneFieldExistsQuery.getDocValuesDocIdSetIterator("weight", lReader.leaves().single().reader())!!
                    assertEquals(lIt.nextDoc(), kIt.nextDoc())
                }
            }
        }
    }
}
