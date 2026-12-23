package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IntPointField
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.queryparser.flexible.core.QueryNodeException
import com.oddlyclever.kucene.queryparser.flexible.core.QueryNodeParseException
import com.oddlyclever.kucene.queryparser.flexible.core.QueryParserHelper
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.AnyQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.BooleanQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.BoostQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.FieldQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.FuzzyQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.MatchNoDocsQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.ModifierQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.SlopQueryNode
import com.oddlyclever.kucene.queryparser.flexible.messages.MessageImpl
import com.oddlyclever.kucene.queryparser.flexible.standard.builders.AnyQueryNodeBuilder
import com.oddlyclever.kucene.queryparser.flexible.standard.builders.BoostQueryNodeBuilder
import com.oddlyclever.kucene.queryparser.flexible.standard.builders.FuzzyQueryNodeBuilder
import com.oddlyclever.kucene.queryparser.flexible.standard.builders.MatchNoDocsQueryNodeBuilder
import com.oddlyclever.kucene.queryparser.flexible.standard.builders.MultiPhraseQueryNodeBuilder
import com.oddlyclever.kucene.queryparser.flexible.standard.builders.RegexpQueryNodeBuilder
import com.oddlyclever.kucene.queryparser.flexible.standard.builders.StandardQueryTreeBuilder
import com.oddlyclever.kucene.queryparser.flexible.standard.builders.SynonymQueryNodeBuilder
import com.oddlyclever.kucene.queryparser.flexible.standard.builders.TermRangeQueryNodeBuilder
import com.oddlyclever.kucene.queryparser.flexible.standard.config.NumberDateFormat
import com.oddlyclever.kucene.queryparser.flexible.standard.config.StandardQueryConfigHandler
import com.oddlyclever.kucene.queryparser.flexible.standard.config.StandardQueryConfigHandler.ConfigurationKeys
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.RegexpQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.SynonymQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.TermRangeQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.parser.StandardSyntaxParser
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.AllowLeadingWildcardProcessor
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.BooleanSingleChildOptimizationQueryNodeProcessor
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.BoostQueryNodeProcessor
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.DefaultPhraseSlopQueryNodeProcessor
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.FuzzyQueryNodeProcessor
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.MultiFieldQueryNodeProcessor
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.MultiTermRewriteMethodProcessor
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.PhraseSlopQueryNodeProcessor
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.PointQueryNodeProcessor
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.RegexpQueryNodeProcessor
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.RemoveEmptyNonLeafQueryNodeProcessor
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.StandardQueryNodeProcessorPipeline
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.TermRangeQueryNodeProcessor
import com.oddlyclever.kucene.DateTools
import com.oddlyclever.kucene.MultiTermRewrite
import org.apache.lucene.analysis.core.WhitespaceAnalyzer as LuceneWhitespaceAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.IntPoint as LuceneIntPoint
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.queryparser.flexible.core.QueryNodeException as LQueryNodeException
import org.apache.lucene.queryparser.flexible.core.QueryNodeParseException as LQueryNodeParseException
import org.apache.lucene.queryparser.flexible.core.nodes.AnyQueryNode as LAnyQueryNode
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode as LFieldQueryNode
import org.apache.lucene.queryparser.flexible.core.nodes.FuzzyQueryNode as LFuzzyQueryNode
import org.apache.lucene.queryparser.flexible.core.nodes.MatchNoDocsQueryNode as LMatchNoDocsQueryNode
import org.apache.lucene.queryparser.flexible.standard.StandardQueryParser as LuceneStandardQueryParser
import org.apache.lucene.queryparser.flexible.standard.builders.AnyQueryNodeBuilder as LAnyQueryNodeBuilder
import org.apache.lucene.queryparser.flexible.standard.builders.BoostQueryNodeBuilder as LBoostQueryNodeBuilder
import org.apache.lucene.queryparser.flexible.standard.builders.FuzzyQueryNodeBuilder as LFuzzyQueryNodeBuilder
import org.apache.lucene.queryparser.flexible.standard.builders.MatchNoDocsQueryNodeBuilder as LMatchNoDocsQueryNodeBuilder
import org.apache.lucene.queryparser.flexible.standard.builders.MultiPhraseQueryNodeBuilder as LMultiPhraseQueryNodeBuilder
import org.apache.lucene.queryparser.flexible.standard.builders.RegexpQueryNodeBuilder as LRegexpQueryNodeBuilder
import org.apache.lucene.queryparser.flexible.standard.builders.SynonymQueryNodeBuilder as LSynonymQueryNodeBuilder
import org.apache.lucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode as LMultiPhraseQueryNode
import org.apache.lucene.queryparser.flexible.standard.nodes.RegexpQueryNode as LRegexpQueryNode
import org.apache.lucene.queryparser.flexible.standard.nodes.SynonymQueryNode as LSynonymQueryNode
import org.apache.lucene.queryparser.flexible.standard.config.PointsConfig as LucenePointsConfig
import org.apache.lucene.queryparser.flexible.core.nodes.BoostQueryNode as LBoostQueryNode
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.MultiTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import java.text.NumberFormat
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LuceneQueryParserUntestedParityTest {

    private data class Row(val id: String, val title: String, val body: String, val year: Int)

    private fun withIndices(block: (InMemoryIndex, IndexSearcher) -> Unit) {
        val rows = listOf(
            Row("1", "red fox", "quick brown fox jumps over lazy dog", 2024),
            Row("2", "blue cat", "quick red cat sleeps beside happy dog", 2020),
            Row("3", "green leaf", "slow blue turtle hides under green leaf", 2018),
            Row("4", "alpha beta", "gamma delta epsilon zeta", 2022),
        )
        val kIndex = InMemoryIndex(StandardAnalyzer)
        val dir = ByteBuffersDirectory()
        val lAnalyzer = LuceneWhitespaceAnalyzer()
        IndexWriter(dir, IndexWriterConfig(lAnalyzer)).use { writer ->
            for (r in rows) {
                kIndex.addDocument(
                    Document.of(
                        StringField("id", r.id),
                        TextField("title", r.title),
                        TextField("body", r.body),
                        IntPointField("year", r.year),
                    ),
                )
                writer.addDocument(
                    LuceneDocument().apply {
                        add(LuceneStringField("id", r.id, LuceneField.Store.YES))
                        add(LuceneTextField("title", r.title, LuceneField.Store.NO))
                        add(LuceneTextField("body", r.body, LuceneField.Store.NO))
                        add(LuceneIntPoint("year", r.year))
                    },
                )
            }
        }
        DirectoryReader.open(dir).use { reader ->
            block(kIndex, IndexSearcher(reader))
        }
        dir.close()
    }

    private fun kIds(index: InMemoryIndex, query: Query): Set<String> =
        index.search(query, 10).scoreDocs.mapNotNull { index.document(it.docId).get("id") }.toSet()

    private fun lIds(searcher: IndexSearcher, query: org.apache.lucene.search.Query): Set<String> {
        val stored = searcher.storedFields()
        return searcher.search(query, 10).scoreDocs.mapNotNull { stored.document(it.doc).get("id") }.toSet()
    }

    @Test
    fun flexibleProcessorsMatchLucene106SearchResults() = withIndices { kIndex, lSearcher ->
        val lAnalyzer = LuceneWhitespaceAnalyzer()
        val intFmt = NumberFormat.getIntegerInstance(Locale.ROOT)
        val lPoints = mapOf("year" to LucenePointsConfig(intFmt, Int::class.javaObjectType))

        val kConfig = StandardQueryConfigHandler().apply {
            set(ConfigurationKeys.POINTS_CONFIG_MAP, mapOf("year" to PointsConfig(PointsType.Int)))
            set(ConfigurationKeys.MULTI_FIELDS, arrayOf<CharSequence>("title", "body"))
            set(ConfigurationKeys.PHRASE_SLOP, 3)
            set(ConfigurationKeys.MULTI_TERM_REWRITE_METHOD, MultiTermRewrite.ScoringBoolean)
        }
        val kHelper = QueryParserHelper(
            config = kConfig,
            syntaxParser = StandardSyntaxParser(),
            processor = StandardQueryNodeProcessorPipeline(kConfig),
            builder = StandardQueryTreeBuilder(),
        )
        val lParser = LuceneStandardQueryParser(lAnalyzer).apply {
            pointsConfigMap = lPoints
            multiFields = arrayOf<CharSequence>("title", "body")
            phraseSlop = 3
            multiTermRewriteMethod = MultiTermQuery.SCORING_BOOLEAN_REWRITE
        }

        val queries = listOf(
            "year:2024",
            "fox",
            "\"quick fox\"",
            "\"quick dog\"~2",
            "turtl~1",
            "body:/qui.*/",
            "body:[alpha TO cat]",
            "fox^2.5",
            "qu*",
            "(red)",
        )
        for (q in queries) {
            val kQ = kHelper.parse(q, "") as Query
            val lQ = lParser.parse(q, "")
            assertEquals(lIds(lSearcher, lQ), kIds(kIndex, kQ), "Mismatch for flexible query: $q")
        }

        // Direct processor pipeline exercises for single-child, empty-non-leaf, boost, rewrite, point, multifield, slop
        val singleChild = BooleanSingleChildOptimizationQueryNodeProcessor().process(
            BooleanQueryNode(listOf(FieldQueryNode("body", "fox"))),
        )
        assertTrue(singleChild is FieldQueryNode)

        val pruned = RemoveEmptyNonLeafQueryNodeProcessor().process(
            BooleanQueryNode(listOf(BooleanQueryNode(emptyList()), FieldQueryNode("body", "fox"))),
        )
        assertEquals(1, pruned.getChildren()?.size)

        val mfProc = MultiFieldQueryNodeProcessor().apply { setQueryConfigHandler(kConfig) }
        val mfNode = mfProc.process(FieldQueryNode(null, "fox"))
        assertEquals(2, mfNode.getChildren()?.firstOrNull()?.getChildren()?.size)

        val slopProc = DefaultPhraseSlopQueryNodeProcessor().apply { setQueryConfigHandler(kConfig) }
        val phraseNode = com.oddlyclever.kucene.queryparser.flexible.core.nodes.TokenizedPhraseQueryNode().apply {
            add(FieldQueryNode("body", "quick"))
            add(FieldQueryNode("body", "fox"))
        }
        val slopNode = slopProc.process(phraseNode)
        assertTrue(slopNode is SlopQueryNode && slopNode.getValue() == 3)

        val explicitSlop = PhraseSlopQueryNodeProcessor().process(
            SlopQueryNode(phraseNode.cloneTree(), 1),
        )
        assertTrue(explicitSlop is SlopQueryNode && explicitSlop.getValue() == 1)
        val unwrappedSlop = PhraseSlopQueryNodeProcessor().process(
            SlopQueryNode(QuotedFieldQueryNode("body", "quick"), 1),
        )
        assertTrue(unwrappedSlop is QuotedFieldQueryNode)

        val ptProc = PointQueryNodeProcessor().apply { setQueryConfigHandler(kConfig) }
        assertTrue(ptProc.process(FieldQueryNode("year", "2024")) != null)

        val fzProc = FuzzyQueryNodeProcessor().apply { setQueryConfigHandler(kConfig) }
        assertTrue(fzProc.process(FuzzyQueryNode("body", "turtl", 1f)) is FuzzyQueryNode)

        val rxProc = RegexpQueryNodeProcessor().apply { setQueryConfigHandler(kConfig) }
        assertTrue(rxProc.process(RegexpQueryNode("body", "qui.*")) is RegexpQueryNode)

        val trProc = TermRangeQueryNodeProcessor().apply { setQueryConfigHandler(kConfig) }
        val trOut = trProc.process(
            TermRangeQueryNode(
                FieldQueryNode("body", "alpha"),
                FieldQueryNode("body", "cat"),
                lowerInclusive = true,
                upperInclusive = true,
            ),
        )
        assertTrue(trOut is TermRangeQueryNode)

        val boostProc = BoostQueryNodeProcessor().apply { setQueryConfigHandler(kConfig) }
        val boostOut = boostProc.process(BoostQueryNode(FieldQueryNode("body", "fox"), 2.0f))
        assertTrue(boostOut is BoostQueryNode)

        val rewriteProc = MultiTermRewriteMethodProcessor().apply { setQueryConfigHandler(kConfig) }
        assertTrue(rewriteProc.process(RegexpQueryNode("body", "qui.*")) != null)

        // AllowLeadingWildcardProcessor: rejected by default, allowed when configured
        val lRejectParser = LuceneStandardQueryParser(lAnalyzer).apply { allowLeadingWildcard = false }
        val kRejectConfig = StandardQueryConfigHandler().apply {
            set(ConfigurationKeys.ALLOW_LEADING_WILDCARD, false)
        }
        val kRejectHelper = QueryParserHelper(
            config = kRejectConfig,
            syntaxParser = StandardSyntaxParser(),
            processor = StandardQueryNodeProcessorPipeline(kRejectConfig),
            builder = StandardQueryTreeBuilder(),
        )
        assertFailsWith<LQueryNodeException> { lRejectParser.parse("*fox", "body") }
        assertFailsWith<QueryNodeException> { kRejectHelper.parse("*fox", "body") }

        val lAllowParser = LuceneStandardQueryParser(lAnalyzer).apply { allowLeadingWildcard = true }
        val kAllowConfig = StandardQueryConfigHandler().apply {
            set(ConfigurationKeys.ALLOW_LEADING_WILDCARD, true)
        }
        val kAllowHelper = QueryParserHelper(
            config = kAllowConfig,
            syntaxParser = StandardSyntaxParser(),
            processor = StandardQueryNodeProcessorPipeline(kAllowConfig),
            builder = StandardQueryTreeBuilder(),
        )
        val allowLeadProc = AllowLeadingWildcardProcessor().apply { setQueryConfigHandler(kAllowConfig) }
        assertTrue(allowLeadProc.process(FieldQueryNode("body", "fox")) is FieldQueryNode)
        assertEquals(
            lIds(lSearcher, lAllowParser.parse("*ox", "body")),
            kIds(kIndex, kAllowHelper.parse("*ox", "body") as Query),
        )
    }

    @Test
    fun flexibleNodesBuildersNumberDateFormatAndErrorsMatchLucene106() = withIndices { kIndex, lSearcher ->
        // AnyQueryNode + AnyQueryNodeBuilder
        val kAnyQ = AnyQueryNodeBuilder().build(
            AnyQueryNode(listOf(FieldQueryNode("body", "quick"), FieldQueryNode("body", "lazy"), FieldQueryNode("body", "alpha")), "body", 2),
        )
        val lAnyQ = LAnyQueryNodeBuilder().build(
            LAnyQueryNode(listOf(LFieldQueryNode("body", "quick", 0, 5), LFieldQueryNode("body", "lazy", 0, 4), LFieldQueryNode("body", "alpha", 0, 5)), "body", 2),
        )
        assertEquals(lIds(lSearcher, lAnyQ), kIds(kIndex, kAnyQ))

        // BoostQueryNode + BoostQueryNodeBuilder (child carries QUERY_TREE_BUILDER_TAGID when called directly)
        val kBoostChild = FieldQueryNode("body", "fox").apply {
            setTag(
                com.oddlyclever.kucene.queryparser.flexible.core.builders.QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID,
                com.oddlyclever.kucene.TermQuery("body", "fox"),
            )
        }
        val kBoostQ = BoostQueryNodeBuilder().build(BoostQueryNode(kBoostChild, 2.0f))!!
        val lBoostChild = LFieldQueryNode("body", "fox", 0, 3).apply {
            setTag(
                org.apache.lucene.queryparser.flexible.core.builders.QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID,
                org.apache.lucene.search.TermQuery(org.apache.lucene.index.Term("body", "fox")),
            )
        }
        val lBoostQ = LBoostQueryNodeBuilder().build(LBoostQueryNode(lBoostChild, 2.0f))
        assertEquals(lIds(lSearcher, lBoostQ), kIds(kIndex, kBoostQ))

        // FuzzyQueryNode + FuzzyQueryNodeBuilder
        val kFuzzyQ = FuzzyQueryNodeBuilder().build(FuzzyQueryNode("body", "turtl", 1.0f))
        val lFuzzyQ = LFuzzyQueryNodeBuilder().build(LFuzzyQueryNode("body", "turtl", 1.0f, 0, 5))
        assertEquals(lIds(lSearcher, lFuzzyQ), kIds(kIndex, kFuzzyQ))

        // RegexpQueryNode + RegexpQueryNodeBuilder
        val kRxQ = RegexpQueryNodeBuilder().build(RegexpQueryNode("body", "qui.*"))
        val lRxQ = LRegexpQueryNodeBuilder().build(LRegexpQueryNode("body", "qui.*", 0, 5))
        assertEquals(lIds(lSearcher, lRxQ), kIds(kIndex, kRxQ))

        // TermRangeQueryNodeBuilder
        val kRangeQ = TermRangeQueryNodeBuilder().build(
            TermRangeQueryNode(FieldQueryNode("body", "alpha"), FieldQueryNode("body", "cat"), true, true),
        )
        assertTrue(kIds(kIndex, kRangeQ).isNotEmpty())

        // MatchNoDocsQueryNodeBuilder
        val kNoDocs = MatchNoDocsQueryNodeBuilder().build(MatchNoDocsQueryNode())
        val lNoDocs = LMatchNoDocsQueryNodeBuilder().build(LMatchNoDocsQueryNode())
        assertEquals(lIds(lSearcher, lNoDocs), kIds(kIndex, kNoDocs))

        // MultiPhraseQueryNode + MultiPhraseQueryNodeBuilder (children carry QUERY_TREE_BUILDER_TAGID when called directly)
        val kTag = com.oddlyclever.kucene.queryparser.flexible.core.builders.QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID
        val lTag = org.apache.lucene.queryparser.flexible.core.builders.QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID
        val kMpNode = MultiPhraseQueryNode().apply {
            add(FieldQueryNode("body", "quick").apply { setPositionIncrement(0); setTag(kTag, com.oddlyclever.kucene.TermQuery("body", "quick")) })
            add(FieldQueryNode("body", "brown").apply { setPositionIncrement(1); setTag(kTag, com.oddlyclever.kucene.TermQuery("body", "brown")) })
        }
        val lMpNode = LMultiPhraseQueryNode().apply {
            add(LFieldQueryNode("body", "quick", 0, 5).apply { positionIncrement = 0; setTag(lTag, org.apache.lucene.search.TermQuery(org.apache.lucene.index.Term("body", "quick"))) })
            add(LFieldQueryNode("body", "brown", 0, 5).apply { positionIncrement = 1; setTag(lTag, org.apache.lucene.search.TermQuery(org.apache.lucene.index.Term("body", "brown"))) })
        }
        assertEquals(
            lIds(lSearcher, LMultiPhraseQueryNodeBuilder().build(lMpNode)),
            kIds(kIndex, MultiPhraseQueryNodeBuilder().build(kMpNode)),
        )

        // SynonymQueryNode + SynonymQueryNodeBuilder
        val kSynNode = SynonymQueryNode(
            listOf(
                FieldQueryNode("body", "fox").apply { setTag(kTag, com.oddlyclever.kucene.TermQuery("body", "fox")) },
                FieldQueryNode("body", "turtle").apply { setTag(kTag, com.oddlyclever.kucene.TermQuery("body", "turtle")) },
            ),
        )
        val lSynNode = LSynonymQueryNode(
            listOf(
                LFieldQueryNode("body", "fox", 0, 3).apply { setTag(lTag, org.apache.lucene.search.TermQuery(org.apache.lucene.index.Term("body", "fox"))) },
                LFieldQueryNode("body", "turtle", 0, 6).apply { setTag(lTag, org.apache.lucene.search.TermQuery(org.apache.lucene.index.Term("body", "turtle"))) },
            ),
        )
        assertEquals(
            lIds(lSearcher, LSynonymQueryNodeBuilder().build(lSynNode)),
            kIds(kIndex, SynonymQueryNodeBuilder().build(kSynNode)),
        )

        // NumberDateFormat round-trip
        val fmt = NumberDateFormat(DateTools.Resolution.DAY)
        val epoch = fmt.parse("2024-05-10")
        assertEquals("2024-05-10", fmt.format(epoch))

        // QueryNodeParseException on invalid syntax matches Lucene
        assertFailsWith<LQueryNodeParseException> {
            LuceneStandardQueryParser(LuceneWhitespaceAnalyzer()).parse("body:(unclosed", "body")
        }
        val kParseErr = assertFailsWith<QueryNodeParseException> {
            StandardSyntaxParser().parse("body:(unclosed", "body")
        }
        assertTrue(kParseErr.getQuery()?.toString()?.contains("unclosed") == true)

        // Direct QueryNodeException check
        val qne = QueryNodeException(MessageImpl("EMPTY_MESSAGE"))
        assertTrue(qne.getLocalizedMessage().isNotEmpty())
        assertTrue(ModifierQueryNode(FieldQueryNode("body", "fox"), ModifierQueryNode.Modifier.MOD_REQ).toString().isNotEmpty())
    }
}
