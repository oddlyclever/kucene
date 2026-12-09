package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.highlighter.matchhighlight.BreakIteratorShrinkingAdjuster
import com.oddlyclever.kucene.highlighter.matchhighlight.FieldValueHighlighters
import com.oddlyclever.kucene.highlighter.matchhighlight.MatchHighlighter
import com.oddlyclever.kucene.highlighter.matchhighlight.OffsetRange
import com.oddlyclever.kucene.highlighter.matchhighlight.Passage
import com.oddlyclever.kucene.highlighter.matchhighlight.PassageFormatter
import com.oddlyclever.kucene.highlighter.matchhighlight.PassageSelector
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.highlight.OffsetLimitTokenFilter as LuceneOffsetLimitTokenFilter
import org.apache.lucene.search.matchhighlight.BreakIteratorShrinkingAdjuster as LuceneBreakIteratorShrinkingAdjuster
import org.apache.lucene.search.matchhighlight.FieldValueHighlighters as LuceneFieldValueHighlighters
import org.apache.lucene.search.matchhighlight.MatchHighlighter as LuceneMatchHighlighter
import org.apache.lucene.search.matchhighlight.OffsetRange as LuceneOffsetRange
import org.apache.lucene.search.matchhighlight.Passage as LucenePassage
import org.apache.lucene.search.matchhighlight.PassageFormatter as LucenePassageFormatter
import org.apache.lucene.search.matchhighlight.PassageSelector as LucenePassageSelector
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneMatchHighlighterParityTest {
    @Test
    fun passageSelectorAdjusterAndFormatterMatchLucene106() {
        val text = "The quick brown fox jumps over the lazy dog while coding."

        val kAdjuster = BreakIteratorShrinkingAdjuster(WordBreakIterator())
        val lAdjuster = LuceneBreakIteratorShrinkingAdjuster()

        val windows = listOf(
            0 to text.length,
            2 to 23,
            5 to 41,
        )
        for ((from, to) in windows) {
            val markersK = listOf(OffsetRange(10, 15))
            val markersL = listOf(LuceneOffsetRange(10, 15))

            kAdjuster.currentValue(text)
            lAdjuster.currentValue(text)
            val adjK = kAdjuster.adjust(Passage(from, to, markersK))
            val adjL = lAdjuster.adjust(LucenePassage(from, to, markersL))
            assertEquals(adjL.from, adjK.from, "Adjusted start mismatch for ($from, $to)")
            assertEquals(adjL.to, adjK.to, "Adjusted end mismatch for ($from, $to)")
        }

        val overlapCases = listOf(
            listOf(OffsetRange(4, 15), OffsetRange(10, 19)),
            listOf(OffsetRange(4, 19), OffsetRange(10, 15)),
            listOf(OffsetRange(4, 9), OffsetRange(10, 15)),
        )
        val kFmt = PassageFormatter("...", { "[" }, { "]" })
        val lFmt = LucenePassageFormatter("...", { "[" }, { "]" })
        val kSelector = PassageSelector(PassageSelector.DEFAULT_SCORER, BreakIteratorShrinkingAdjuster())
        val lSelector = LucenePassageSelector(LucenePassageSelector.DEFAULT_SCORER, LuceneBreakIteratorShrinkingAdjuster())

        for (markers in overlapCases) {
            val pickedK = kSelector.pickBest(text, markers, 24, 2)
            val pickedL = lSelector.pickBest(text, markers.map { LuceneOffsetRange(it.from, it.to) }, 24, 2)
            assertEquals(
                lFmt.format(text, pickedL, listOf(LuceneOffsetRange(0, text.length))),
                kFmt.format(text, pickedK, listOf(OffsetRange(0, text.length))),
            )

            val fullK = Passage(0, text.length, markers)
            val fullL = LucenePassage(0, text.length, markers.map { LuceneOffsetRange(it.from, it.to) })
            assertEquals(
                lFmt.format(text, listOf(fullL), listOf(LuceneOffsetRange(0, text.length))),
                kFmt.format(text, listOf(fullK), listOf(OffsetRange(0, text.length))),
            )
        }
    }

    @Test
    fun offsetLimitTokenFilterMatchesLucene106() {
        val text = "one two three four five six"
        val limit = 10
        val kTokens = OffsetLimitTokenFilter(limit).wrap(StandardAnalyzer).tokenize("f", text).map { it.term }

        val lAnalyzer = LuceneStandardAnalyzer()
        val lTokens = ArrayList<String>()
        val rawStream = lAnalyzer.tokenStream("f", text)
        val limited: TokenStream = LuceneOffsetLimitTokenFilter(rawStream, limit)
        val attr = limited.addAttribute(CharTermAttribute::class.java)
        limited.reset()
        while (limited.incrementToken()) {
            lTokens.add(attr.toString())
        }
        limited.end()
        limited.close()

        assertEquals(lTokens, kTokens)
    }

    @Test
    fun endToEndMatchHighlighterMatchesLucene106() {
        val docsData = listOf(
            Triple("1", "Search Engine Architecture", "Inverted indexes support fast phrase query matching and snippet highlighting."),
            Triple("2", "Query Execution Notes", "Boolean queries combine term query clauses and phrase spans cleanly."),
        )

        val kIndex = InMemoryIndex(StandardAnalyzer)
        val lDir = ByteBuffersDirectory()
        val lAnalyzer = LuceneStandardAnalyzer(org.apache.lucene.analysis.CharArraySet.EMPTY_SET)
        IndexWriter(lDir, IndexWriterConfig(lAnalyzer)).use { writer ->
            for ((id, title, body) in docsData) {
                kIndex.addDocument(
                    Document(
                        listOf(
                            StringField("id", id, stored = true),
                            TextField("title", title, stored = true),
                            TextField("body", body, stored = true),
                        ),
                    ),
                )
                val lDoc = LuceneDocument().apply {
                    add(LuceneStringField("id", id, Field.Store.YES))
                    add(LuceneTextField("title", title, Field.Store.YES))
                    add(LuceneTextField("body", body, Field.Store.YES))
                }
                writer.addDocument(lDoc)
            }
        }

        val kSearcher = IndexSearcher(kIndex.asReader())
        val kQuery1 = TermQuery("body", "highlighting")
        val kQuery2 = PhraseQuery("body", listOf("phrase", "query"))
        val kBool = BooleanQuery(
            listOf(
                BooleanClause(kQuery1, Occur.Should),
                BooleanClause(kQuery2, Occur.Should),
            ),
        )
        val kHighlighter = MatchHighlighter(kSearcher, StandardAnalyzer)
            .appendFieldHighlighter(FieldValueHighlighters.verbatimValue("id"))
            .appendFieldHighlighter(FieldValueHighlighters.maxLeadingCharacters(15, "...", setOf("title")))
            .appendFieldHighlighter(
                FieldValueHighlighters.highlighted(
                    maxPassageWindow = 60,
                    maxPassages = 2,
                    passageFormatter = PassageFormatter("...", "<em>", "</em>"),
                    matchFields = { it == "body" },
                ),
            )
            .appendFieldHighlighter(FieldValueHighlighters.skipRemaining())
        val kResults = kHighlighter.highlight(kSearcher.search(kBool, 10), kQuery1, kQuery2)

        DirectoryReader.open(lDir).use { lReader ->
            val lSearcher = LuceneIndexSearcher(lReader)
            val lQuery1 = LuceneTermQuery(LuceneTerm("body", "highlighting"))
            val lQuery2 = LucenePhraseQuery.Builder()
                .add(LuceneTerm("body", "phrase"))
                .add(LuceneTerm("body", "query"))
                .build()
            val lBool = LuceneBooleanQuery.Builder()
                .add(lQuery1, LuceneBooleanClause.Occur.SHOULD)
                .add(lQuery2, LuceneBooleanClause.Occur.SHOULD)
                .build()

            val lHighlighter = LuceneMatchHighlighter(lSearcher, lAnalyzer)
                .appendFieldHighlighter(LuceneFieldValueHighlighters.verbatimValue("id"))
                .appendFieldHighlighter(LuceneFieldValueHighlighters.maxLeadingCharacters(15, "...", setOf("title")))
                .appendFieldHighlighter(
                    LuceneFieldValueHighlighters.highlighted(
                        60,
                        2,
                        LucenePassageFormatter("...", "<em>", "</em>"),
                    ) { it == "body" },
                )
                .appendFieldHighlighter(LuceneFieldValueHighlighters.skipRemaining())
            val lResults = lHighlighter.highlight(lSearcher.search(lBool, 10), lQuery1, lQuery2).toList()

            assertEquals(lResults.size, kResults.size)
            for (i in lResults.indices) {
                assertEquals(lResults[i].docId, kResults[i].docId)
                assertEquals(lResults[i].fields.keys, kResults[i].fields.keys)
                for ((field, expectedSnippets) in lResults[i].fields) {
                    assertEquals(expectedSnippets, kResults[i].fields[field], "Field '$field' mismatch on doc ${lResults[i].docId}")
                }
            }
        }
    }
}
