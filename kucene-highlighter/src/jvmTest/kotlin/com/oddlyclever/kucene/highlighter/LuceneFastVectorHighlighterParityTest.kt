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
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.FieldType as LuceneFieldType
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.BoostQuery as LuceneBoostQuery
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.PrefixQuery as LucenePrefixQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.highlight.SimpleHTMLEncoder as LuceneSimpleHTMLEncoder
import org.apache.lucene.search.vectorhighlight.BaseFragmentsBuilder as LuceneBaseFragmentsBuilder
import org.apache.lucene.search.vectorhighlight.FastVectorHighlighter as LuceneFastVectorHighlighter
import org.apache.lucene.search.vectorhighlight.ScoreOrderFragmentsBuilder as LuceneScoreOrderFragmentsBuilder
import org.apache.lucene.search.vectorhighlight.SimpleBoundaryScanner as LuceneSimpleBoundaryScanner
import org.apache.lucene.search.vectorhighlight.SimpleFragListBuilder as LuceneSimpleFragListBuilder
import org.apache.lucene.search.vectorhighlight.SimpleFragmentsBuilder as LuceneSimpleFragmentsBuilder
import org.apache.lucene.search.vectorhighlight.SingleFragListBuilder as LuceneSingleFragListBuilder
import org.apache.lucene.search.vectorhighlight.WeightedFragListBuilder as LuceneWeightedFragListBuilder
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneFastVectorHighlighterParityTest {
    private val vectorFieldType = LuceneFieldType(LuceneTextField.TYPE_STORED).apply {
        setStoreTermVectors(true)
        setStoreTermVectorPositions(true)
        setStoreTermVectorOffsets(true)
        freeze()
    }

    @Test
    fun booleanPhraseWeightedAndSingleFragListMatchLucene106() {
        val docs = listOf(
            "the quick brown fox jumps cleanly over the lazy brown dog and finds a quiet meadow. " +
                "later the rare obsidian wolf joined the quick brown fox near twilight <end>.",
            "another short record talking about brown fox trails",
            "unrelated document with neither predator nor canine",
        )

        val lDir = ByteBuffersDirectory()
        LuceneStandardAnalyzer(CharArraySet.EMPTY_SET).use { analyzer ->
            IndexWriter(lDir, IndexWriterConfig(analyzer)).use { w ->
                for (text in docs) {
                    w.addDocument(LuceneDocument().apply { add(LuceneField("body", text, vectorFieldType)) })
                }
                w.commit()
            }
        }

        val kIndex = InMemoryIndex()
        for (text in docs) {
            kIndex.addDocument(Document.of(TextField("body", text, stored = true)))
        }
        val kr = kIndex.asReader()

        DirectoryReader.open(lDir).use { lr ->
            // 1. Overlapping phrases with strict phraseHighlight = true
            val lPhrase = LuceneBooleanQuery.Builder()
                .add(LucenePhraseQuery("body", "quick", "brown"), LuceneBooleanClause.Occur.SHOULD)
                .add(LucenePhraseQuery("body", "brown", "fox"), LuceneBooleanClause.Occur.SHOULD)
                .build()
            val kPhrase = BooleanQuery.of(
                BooleanClause(PhraseQuery("body", listOf("quick", "brown")), Occur.Should),
                BooleanClause(PhraseQuery("body", listOf("brown", "fox")), Occur.Should),
            )

            val lfvh = LuceneFastVectorHighlighter()
            val kfvh = FastVectorHighlighter()
            assertEquals(
                lfvh.getBestFragment(lfvh.getFieldQuery(lPhrase, lr), lr, 0, "body", 60),
                kfvh.getBestFragment(kfvh.getFieldQuery(kPhrase, kr), kr, 0, "body", 60),
            )

            // 2. Boosted boolean + WeightedFragListBuilder + ScoreOrderFragmentsBuilder + SimpleHTMLEncoder
            val lWeighted = LuceneBooleanQuery.Builder()
                .add(LuceneTermQuery(LuceneTerm("body", "brown")), LuceneBooleanClause.Occur.SHOULD)
                .add(LuceneBoostQuery(LuceneTermQuery(LuceneTerm("body", "obsidian")), 2.5f), LuceneBooleanClause.Occur.SHOULD)
                .build()
            val kWeighted = BooleanQuery.of(
                BooleanClause(TermQuery("body", "brown"), Occur.Should),
                BooleanClause(BoostQuery(TermQuery("body", "obsidian"), 2.5f), Occur.Should),
            )

            assertContentEquals(
                lfvh.getBestFragments(
                    lfvh.getFieldQuery(lWeighted, lr),
                    lr,
                    0,
                    "body",
                    45,
                    3,
                    LuceneWeightedFragListBuilder(),
                    LuceneScoreOrderFragmentsBuilder(),
                    arrayOf("<em>"),
                    arrayOf("</em>"),
                    LuceneSimpleHTMLEncoder(),
                ),
                kfvh.getBestFragments(
                    kfvh.getFieldQuery(kWeighted, kr),
                    kr,
                    0,
                    "body",
                    45,
                    3,
                    WeightedFragListBuilder(),
                    ScoreOrderFragmentsBuilder(),
                    arrayOf("<em>"),
                    arrayOf("</em>"),
                    SimpleHTMLEncoder(),
                )?.toTypedArray(),
            )

            // 3. SingleFragListBuilder + SimpleFragmentsBuilder
            val lSingle = LuceneFastVectorHighlighter(
                true,
                true,
                LuceneSingleFragListBuilder(),
                LuceneSimpleFragmentsBuilder(),
            )
            val kSingle = FastVectorHighlighter(
                true,
                true,
                SingleFragListBuilder(),
                SimpleFragmentsBuilder(),
            )
            assertEquals(
                lSingle.getBestFragment(lSingle.getFieldQuery(lWeighted, lr), lr, 0, "body", 30),
                kSingle.getBestFragment(kSingle.getFieldQuery(kWeighted, kr), kr, 0, "body", 30),
            )

            // 4. PrefixQuery expansion with reader
            val lPrefix = LucenePrefixQuery(LuceneTerm("body", "obsid"))
            val kPrefix = PrefixQuery("body", "obsid")
            assertEquals(
                lfvh.getBestFragment(lfvh.getFieldQuery(lPrefix, lr), lr, 0, "body", 40),
                kfvh.getBestFragment(kfvh.getFieldQuery(kPrefix, kr), kr, 0, "body", 40),
            )

            // 5. Missing match doc returns null / empty
            assertEquals(
                lfvh.getBestFragment(lfvh.getFieldQuery(lPhrase, lr), lr, 2, "body", 40),
                kfvh.getBestFragment(kfvh.getFieldQuery(kPhrase, kr), kr, 2, "body", 40),
            )
        }
    }

    @Test
    fun discreteMultiValueAndBoundaryScannerMatchLucene106() {
        val values = listOf("first kotlin alpha snippet", "second beta lucene snippet")
        val lDir = ByteBuffersDirectory()
        LuceneStandardAnalyzer(CharArraySet.EMPTY_SET).use { analyzer ->
            IndexWriter(lDir, IndexWriterConfig(analyzer)).use { w ->
                w.addDocument(
                    LuceneDocument().apply {
                        for (v in values) add(LuceneField("body", v, vectorFieldType))
                    },
                )
                w.commit()
            }
        }

        val kIndex = InMemoryIndex()
        kIndex.addDocument(
            Document.of(
                TextField("body", values[0], stored = true),
                TextField("body", values[1], stored = true),
            ),
        )
        val kr = kIndex.asReader()

        DirectoryReader.open(lDir).use { lr ->
            val lQuery = LuceneBooleanQuery.Builder()
                .add(LuceneTermQuery(LuceneTerm("body", "alpha")), LuceneBooleanClause.Occur.SHOULD)
                .add(LuceneTermQuery(LuceneTerm("body", "beta")), LuceneBooleanClause.Occur.SHOULD)
                .build()
            val kQuery = BooleanQuery.of(
                BooleanClause(TermQuery("body", "alpha"), Occur.Should),
                BooleanClause(TermQuery("body", "beta"), Occur.Should),
            )

            val lBuilder = LuceneSimpleFragmentsBuilder(LuceneSimpleBoundaryScanner()).apply {
                isDiscreteMultiValueHighlighting = true
            }
            val kBuilder = SimpleFragmentsBuilder(SimpleBoundaryScanner()).apply {
                discreteMultiValueHighlighting = true
            }

            val lfvh = LuceneFastVectorHighlighter(true, true, LuceneSingleFragListBuilder(), lBuilder)
            val kfvh = FastVectorHighlighter(true, true, SingleFragListBuilder(), kBuilder)

            assertContentEquals(
                lfvh.getBestFragments(lfvh.getFieldQuery(lQuery, lr), lr, 0, "body", 30, 5),
                kfvh.getBestFragments(kfvh.getFieldQuery(kQuery, kr), kr, 0, "body", 30, 5)?.toTypedArray(),
            )
        }
    }
}
