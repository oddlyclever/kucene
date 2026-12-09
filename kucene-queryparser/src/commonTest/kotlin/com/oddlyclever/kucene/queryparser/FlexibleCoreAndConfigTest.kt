package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.DateTools
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.queryparser.flexible.core.QueryNodeError
import com.oddlyclever.kucene.queryparser.flexible.core.QueryNodeException
import com.oddlyclever.kucene.queryparser.flexible.core.QueryNodeParseException
import com.oddlyclever.kucene.queryparser.flexible.core.QueryParserHelper
import com.oddlyclever.kucene.queryparser.flexible.core.builders.QueryBuilder
import com.oddlyclever.kucene.queryparser.flexible.core.builders.QueryTreeBuilder
import com.oddlyclever.kucene.queryparser.flexible.core.config.ConfigurationKey
import com.oddlyclever.kucene.queryparser.flexible.core.messages.QueryParserMessages
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.AndQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.AnyQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.BooleanQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.BoostQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.DeletedQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.FieldQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.FuzzyQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.GroupQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.MatchAllDocsQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.MatchNoDocsQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.ModifierQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.NoTokenFoundQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.OpaqueQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.OrQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.PathQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.PhraseSlopQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.ProximityQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.QueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.SlopQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.TokenizedPhraseQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.parser.EscapeQuerySyntax
import com.oddlyclever.kucene.queryparser.flexible.core.parser.SyntaxParser
import com.oddlyclever.kucene.queryparser.flexible.core.processors.NoChildOptimizationQueryNodeProcessor
import com.oddlyclever.kucene.queryparser.flexible.core.processors.QueryNodeProcessorPipeline
import com.oddlyclever.kucene.queryparser.flexible.core.processors.RemoveDeletedQueryNodesProcessor
import com.oddlyclever.kucene.queryparser.flexible.core.util.QueryNodeOperation
import com.oddlyclever.kucene.queryparser.flexible.core.util.StringUtils
import com.oddlyclever.kucene.queryparser.flexible.core.util.UnescapedCharSequence
import com.oddlyclever.kucene.queryparser.flexible.messages.MessageImpl
import com.oddlyclever.kucene.queryparser.flexible.standard.config.FuzzyConfig
import com.oddlyclever.kucene.queryparser.flexible.standard.config.NumberDateFormat
import com.oddlyclever.kucene.queryparser.flexible.standard.config.StandardQueryConfigHandler
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlexibleCoreAndConfigTest {

    private val identityEscape = object : EscapeQuerySyntax {
        override fun escape(text: CharSequence, type: EscapeQuerySyntax.Type): CharSequence = text
    }

    @Test
    fun messagesUtilsAndNodesWork() {
        val msg = MessageImpl(QueryParserMessages.INVALID_SYNTAX, "bad token")
        assertEquals("Syntax Error: bad token", msg.getLocalizedMessage())
        val ex = QueryNodeParseException(msg).apply {
            setQuery("a:b")
            setErrorLocation(1, 2, ":")
        }
        assertEquals("a:b", ex.getQuery())
        assertEquals(2, ex.getBeginColumn())
        assertEquals(":", ex.getErrorToken())
        assertTrue(QueryNodeException(msg).getLocalizedMessage().contains("bad token"))
        assertEquals(msg, QueryNodeError(msg).getMessageObject())
        assertNull(StringUtils.toString(null))

        val escaped = UnescapedCharSequence(charArrayOf('a', ':', 'b'), booleanArrayOf(false, true, false), 0, 3)
        assertTrue(escaped.wasEscaped(1))
        assertEquals("a\\:b", escaped.toStringEscaped())
        assertEquals("ab", escaped.toString().replace(":", ""))
        assertEquals("a:b", UnescapedCharSequence.toLowerCase(escaped).toString())

        val q1 = FieldQueryNode("f", "one", 0, 3)
        val q2 = QuotedFieldQueryNode("f", "two three", 4, 15)
        val andNode = QueryNodeOperation.logicalAnd(q1, q2) as AndQueryNode
        assertEquals(2, andNode.getChildren()?.size)
        val combined = QueryNodeOperation.logicalAnd(andNode, MatchAllDocsQueryNode()) as AndQueryNode
        assertEquals(3, combined.getChildren()?.size)

        // All remaining node types & formatting
        assertEquals("*:*", MatchAllDocsQueryNode().toQueryString(identityEscape))
        assertTrue(FuzzyQueryNode("f", "term", 1f).apply { setPrefixLength(2) }.toQueryString(identityEscape).contains("~"))
        assertTrue(BoostQueryNode(GroupQueryNode(OrQueryNode(listOf(q1.cloneTree(), q2.cloneTree()))), 2.5f).toQueryString(identityEscape).contains("^2.5"))
        assertTrue(ModifierQueryNode(q1.cloneTree(), ModifierQueryNode.Modifier.MOD_REQ).toQueryString(identityEscape).startsWith("+"))
        assertEquals("@s:'v'", OpaqueQueryNode("s", "v").toQueryString(identityEscape))
        val path = PathQueryNode(listOf(PathQueryNode.QueryText("usr", 0, 3), PathQueryNode.QueryText("bin", 4, 7)))
        assertEquals("/usr/bin", path.toQueryString(identityEscape))
        assertEquals("usr", path.getFirstPathElement())
        assertEquals(1, AnyQueryNode(listOf(q1.cloneTree()), "body", 1).getMinimumMatchingElements())
        assertTrue(PhraseSlopQueryNode(q2.cloneTree(), 2).toQueryString(identityEscape).endsWith("~2"))
        assertTrue(SlopQueryNode(q2.cloneTree(), 1).toQueryString(identityEscape).endsWith("~1"))
        val prox = ProximityQueryNode(listOf(q1.cloneTree()), "body", ProximityQueryNode.Type.NUMBER, 3, true)
        assertTrue(prox.isInOrder())
        assertEquals(3, prox.getDistance())
        val tp = TokenizedPhraseQueryNode().apply { add(FieldQueryNode("body", "foo")) }
        assertEquals("body", tp.getField())
        assertTrue(NoTokenFoundQueryNode().getChildren() == null)
    }

    @Test
    fun processorsBuildersConfigAndHelperPipelineWork() {
        val cfg = StandardQueryConfigHandler()
        assertFalse(cfg.get(StandardQueryConfigHandler.ConfigurationKeys.ALLOW_LEADING_WILDCARD) ?: true)
        cfg.set(StandardQueryConfigHandler.ConfigurationKeys.FIELD_BOOST_MAP, mapOf("title" to 3.0f))
        cfg.set(StandardQueryConfigHandler.ConfigurationKeys.DATE_RESOLUTION, DateTools.Resolution.DAY)
        cfg.set(StandardQueryConfigHandler.ConfigurationKeys.POINTS_CONFIG_MAP, mapOf("price" to PointsConfig(PointsType.Int)))
        val customKey = ConfigurationKey.newInstance<String>()
        cfg.set(customKey, "ok")
        assertEquals("ok", cfg.get(customKey))

        val fc = cfg.getFieldConfig("title")
        assertEquals(3.0f, fc.get(StandardQueryConfigHandler.ConfigurationKeys.BOOST))
        assertEquals(DateTools.Resolution.DAY, fc.get(StandardQueryConfigHandler.ConfigurationKeys.DATE_RESOLUTION))
        val priceFc = cfg.getFieldConfig("price")
        assertEquals(PointsConfig(PointsType.Int), priceFc.get(StandardQueryConfigHandler.ConfigurationKeys.POINTS_CONFIG))

        val fuzzy = FuzzyConfig().apply {
            setPrefixLength(2)
            setMinSimilarity(1f)
        }
        assertEquals(2, fuzzy.getPrefixLength())
        assertEquals(1f, fuzzy.getMinSimilarity())

        val ndf = NumberDateFormat(DateTools.Resolution.DAY)
        val ms = ndf.parse("2025-05-01")
        assertEquals("2025-05-01", ndf.format(ms))

        val pipeline = QueryNodeProcessorPipeline(cfg).apply {
            add(RemoveDeletedQueryNodesProcessor())
            add(NoChildOptimizationQueryNodeProcessor())
        }
        val syntax = SyntaxParser { query, field ->
            val clauses = query.toString().split(' ').map { term ->
                if (term == "DEL") DeletedQueryNode() else FieldQueryNode(field, term)
            }
            BooleanQueryNode(clauses)
        }
        val builder = QueryTreeBuilder().apply {
            setBuilder(FieldQueryNode::class, QueryBuilder { node ->
                val f = node as FieldQueryNode
                TermQuery(f.getFieldAsString() ?: "f", f.getTextAsString())
            })
            setBuilder(BooleanQueryNode::class, QueryBuilder { node ->
                val child = node.getChildren()?.firstOrNull()
                child?.getTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID) as? Query
            })
            setBuilder(MatchNoDocsQueryNode::class, QueryBuilder { com.oddlyclever.kucene.MatchNoDocsQuery })
        }
        val helper = QueryParserHelper(cfg, syntax, pipeline, builder)
        assertEquals(TermQuery("body", "lucene"), helper.parse("DEL lucene", "body"))
        assertEquals(com.oddlyclever.kucene.MatchNoDocsQuery, helper.parse("DEL", "body"))
    }
}
