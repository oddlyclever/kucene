package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FastVectorHighlighterTest {
    private fun indexDocs(vararg texts: String): InMemoryIndex {
        val index = InMemoryIndex()
        for (text in texts) {
            index.addDocument(Document.of(TextField("body", text, stored = true)))
        }
        return index
    }

    @Test
    fun highlightsTermsAndRespectsFieldMatch() {
        val index = InMemoryIndex()
        index.addDocument(
            Document.of(
                TextField("title", "Kotlin vector search", stored = true),
                TextField("body", "Building a fast kotlin highlighter over vector text.", stored = true),
            ),
        )
        val reader = index.asReader()

        val fvhMatch = FastVectorHighlighter(phraseHighlight = true, fieldMatch = true)
        val fqTitleOnly = fvhMatch.getFieldQuery(TermQuery("title", "kotlin"), reader)
        assertNull(fvhMatch.getBestFragment(fqTitleOnly, reader, 0, "body", 50)?.takeIf { "<b>" in it })

        val titleFrag = fvhMatch.getBestFragment(fqTitleOnly, reader, 0, "title", 50)
        assertEquals("<b>Kotlin</b> vector search", titleFrag)

        val fvhAnyField = FastVectorHighlighter(phraseHighlight = true, fieldMatch = false)
        val fqCrossField = fvhAnyField.getFieldQuery(TermQuery("title", "kotlin"), reader)
        val bodyFrag = fvhAnyField.getBestFragment(fqCrossField, reader, 0, "body", 60)
        assertNotNull(bodyFrag)
        assertTrue("<b>kotlin</b>" in bodyFrag)
    }

    @Test
    fun phraseHighlightingAndOverlapExpansion() {
        val index = indexDocs(
            "the quick brown fox jumps over the lazy brown dog and quick rabbit",
        )
        val reader = index.asReader()

        val query = BooleanQuery.of(
            BooleanClause(PhraseQuery("body", listOf("quick", "brown")), Occur.Should),
            BooleanClause(PhraseQuery("body", listOf("brown", "fox")), Occur.Should),
        )

        val strict = FastVectorHighlighter(phraseHighlight = true, fieldMatch = true)
        val strictFrag = strict.getBestFragment(strict.getFieldQuery(query, reader), reader, 0, "body", 80)
        assertNotNull(strictFrag)
        assertTrue("<b>quick brown fox</b>" in strictFrag)
        assertTrue("<b>brown</b> dog" !in strictFrag)
        assertTrue("<b>quick</b> rabbit" !in strictFrag)

        val sloppy = FastVectorHighlighter(phraseHighlight = true, fieldMatch = true)
        val sloppyQuery = PhraseQuery("body", listOf("quick", "fox"), slop = 1)
        val sloppyFrag = sloppy.getBestFragment(sloppy.getFieldQuery(sloppyQuery, reader), reader, 0, "body", 80)
        assertNotNull(sloppyFrag)
        assertTrue("<b>quick</b> brown <b>fox</b>" in sloppyFrag)

        val nonPhrase = FastVectorHighlighter(phraseHighlight = false, fieldMatch = true)
        val nonPhraseFrag = nonPhrase.getBestFragment(nonPhrase.getFieldQuery(query, reader), reader, 0, "body", 100)
        assertNotNull(nonPhraseFrag)
        assertTrue("<b>quick</b> rabbit" in nonPhraseFrag)
    }

    @Test
    fun weightedScoreOrderFragmentsAndBoundaryScanners() {
        val index = indexDocs(
            "first paragraph mentions common alpha term here. " +
                "second section has obsidian <encoded> and common alpha term!",
            "another doc with common alpha term only",
        )
        val reader = index.asReader()

        val query = BooleanQuery.of(
            BooleanClause(TermQuery("body", "alpha"), Occur.Should),
            BooleanClause(BoostQuery(TermQuery("body", "obsidian"), 3.0f), Occur.Should),
        )

        val fvhWeighted = FastVectorHighlighter(
            phraseHighlight = true,
            fieldMatch = true,
            fragListBuilder = WeightedFragListBuilder(),
            fragmentsBuilder = ScoreOrderFragmentsBuilder(
                BaseFragmentsBuilder.DEFAULT_PRE_TAGS,
                BaseFragmentsBuilder.DEFAULT_POST_TAGS,
                BreakIteratorBoundaryScanner(WordBreakIterator()),
            ),
        )
        val fq = fvhWeighted.getFieldQuery(query, reader)
        val biFrags = fvhWeighted.getBestFragments(fq, reader, 0, "body", 40, 2)
        assertNotNull(biFrags)
        assertEquals(2, biFrags.size)
        assertTrue("<b>obsidian</b>" in biFrags[0])

        val frags = fvhWeighted.getBestFragments(
            fieldQuery = fq,
            reader = reader,
            docId = 0,
            fieldName = "body",
            fragCharSize = 50,
            maxNumFragments = 2,
            fragListBuilder = WeightedFragListBuilder(),
            fragmentsBuilder = ScoreOrderFragmentsBuilder(),
            preTags = arrayOf("<mark>"),
            postTags = arrayOf("</mark>"),
            encoder = SimpleHTMLEncoder(),
        )
        assertNotNull(frags)
        assertEquals(2, frags.size)
        assertTrue("<mark>obsidian</mark>" in frags[0])
        assertTrue("&lt;encoded&gt;" in frags[0])
    }

    @Test
    fun singleFragListColoredTagsAndDiscreteMultiValue() {
        val index = InMemoryIndex()
        index.addDocument(
            Document.of(
                TextField("body", "first alpha sentence", stored = true),
                TextField("body", "second beta sentence", stored = true),
            ),
        )
        val reader = index.asReader()
        val query = BooleanQuery.of(
            BooleanClause(TermQuery("body", "alpha"), Occur.Should),
            BooleanClause(TermQuery("body", "beta"), Occur.Should),
        )

        val fb = SimpleFragmentsBuilder(
            BaseFragmentsBuilder.COLORED_PRE_TAGS,
            BaseFragmentsBuilder.COLORED_POST_TAGS,
        ).apply {
            discreteMultiValueHighlighting = true
        }
        val fvh = FastVectorHighlighter(
            phraseHighlight = true,
            fieldMatch = true,
            fragListBuilder = SingleFragListBuilder(),
            fragmentsBuilder = fb,
        )
        val fq = fvh.getFieldQuery(query, reader)
        val frags = fvh.getBestFragments(fq, reader, 0, "body", 50, 5)
        assertNotNull(frags)
        assertEquals(2, frags.size)
        assertTrue("first <b style=\"background:" in frags[0])
        assertTrue("second <b style=\"background:" in frags[1])

        // Multi-term expansion and merged matchedFields
        val multi = InMemoryIndex()
        multi.addDocument(
            Document.of(
                TextField("body", "kotlin search library", stored = true),
                TextField("exact", "kotlin search library", stored = true),
            ),
        )
        val mr = multi.asReader()
        val mfvh = FastVectorHighlighter(fieldMatch = true)
        val mfq = mfvh.getFieldQuery(PrefixQuery("body", "kot"), mr)
        val merged = mfvh.getBestFragments(mfq, mr, 0, "exact", setOf("body", "exact"), 40, 2)
        assertEquals(listOf("<b>kotlin</b> search library"), merged)
    }
}
