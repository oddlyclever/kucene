package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.DateTools
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.queryparser.flexible.core.QueryParserHelper
import com.oddlyclever.kucene.queryparser.flexible.core.builders.QueryBuilder
import com.oddlyclever.kucene.queryparser.flexible.core.builders.QueryTreeBuilder
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.AndQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.BooleanQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.DeletedQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.FieldQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.MatchNoDocsQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.parser.SyntaxParser
import com.oddlyclever.kucene.queryparser.flexible.core.processors.NoChildOptimizationQueryNodeProcessor
import com.oddlyclever.kucene.queryparser.flexible.core.processors.QueryNodeProcessorPipeline
import com.oddlyclever.kucene.queryparser.flexible.core.processors.RemoveDeletedQueryNodesProcessor
import com.oddlyclever.kucene.queryparser.flexible.core.util.QueryNodeOperation
import com.oddlyclever.kucene.queryparser.flexible.core.util.UnescapedCharSequence
import com.oddlyclever.kucene.queryparser.flexible.standard.config.StandardQueryConfigHandler
import org.apache.lucene.document.DateTools as LuceneDateTools
import org.apache.lucene.index.Term
import org.apache.lucene.queryparser.flexible.core.QueryParserHelper as LuceneQueryParserHelper
import org.apache.lucene.queryparser.flexible.core.builders.QueryBuilder as LuceneQueryBuilder
import org.apache.lucene.queryparser.flexible.core.builders.QueryTreeBuilder as LuceneQueryTreeBuilder
import org.apache.lucene.queryparser.flexible.core.nodes.AndQueryNode as LuceneAndQueryNode
import org.apache.lucene.queryparser.flexible.core.nodes.BooleanQueryNode as LuceneBooleanQueryNode
import org.apache.lucene.queryparser.flexible.core.nodes.DeletedQueryNode as LuceneDeletedQueryNode
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode as LuceneFieldQueryNode
import org.apache.lucene.queryparser.flexible.core.nodes.MatchNoDocsQueryNode as LuceneMatchNoDocsQueryNode
import org.apache.lucene.queryparser.flexible.core.parser.SyntaxParser as LuceneSyntaxParser
import org.apache.lucene.queryparser.flexible.core.processors.NoChildOptimizationQueryNodeProcessor as LuceneNoChildOptProcessor
import org.apache.lucene.queryparser.flexible.core.processors.QueryNodeProcessorPipeline as LucenePipeline
import org.apache.lucene.queryparser.flexible.core.processors.RemoveDeletedQueryNodesProcessor as LuceneRemoveDeletedProcessor
import org.apache.lucene.queryparser.flexible.core.util.QueryNodeOperation as LuceneQueryNodeOperation
import org.apache.lucene.queryparser.flexible.core.util.UnescapedCharSequence as LuceneUnescapedCharSequence
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler as LuceneStandardConfigHandler
import org.apache.lucene.search.MatchNoDocsQuery as LuceneMatchNoDocsQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneFlexibleCoreParityTest {

    @Test
    fun utilsProcessorsConfigAndBuildersMatchLucene106() {
        // 1. UnescapedCharSequence parity
        val chars = "foo:bar\\x".toCharArray()
        val flags = BooleanArray(chars.size).apply { this[3] = true }
        val lUnesc = LuceneUnescapedCharSequence(chars, flags, 0, chars.size)
        val kUnesc = UnescapedCharSequence(chars, flags, 0, chars.size)
        assertEquals(lUnesc.toStringEscaped(), kUnesc.toStringEscaped())
        assertEquals(lUnesc.toStringEscaped(charArrayOf(':')), kUnesc.toStringEscaped(charArrayOf(':')))
        assertEquals(lUnesc.wasEscaped(3), kUnesc.wasEscaped(3))

        // 2. QueryNodeOperation.logicalAnd flattening parity
        val lAnd1 = LuceneQueryNodeOperation.logicalAnd(
            LuceneFieldQueryNode("f", "a", 0, 1),
            LuceneFieldQueryNode("f", "b", 2, 3),
        )
        val lAnd2 = LuceneQueryNodeOperation.logicalAnd(lAnd1, LuceneFieldQueryNode("f", "c", 4, 5)) as LuceneAndQueryNode
        val kAnd1 = QueryNodeOperation.logicalAnd(
            FieldQueryNode("f", "a", 0, 1),
            FieldQueryNode("f", "b", 2, 3),
        )
        val kAnd2 = QueryNodeOperation.logicalAnd(kAnd1, FieldQueryNode("f", "c", 4, 5)) as AndQueryNode
        assertEquals(lAnd2.children.size, kAnd2.getChildren()?.size)

        // 3. StandardQueryConfigHandler defaults & FieldBoostMapFCListener parity
        val lCfg = LuceneStandardConfigHandler()
        val kCfg = StandardQueryConfigHandler()
        assertEquals(
            lCfg.get(LuceneStandardConfigHandler.ConfigurationKeys.ALLOW_LEADING_WILDCARD),
            kCfg.get(StandardQueryConfigHandler.ConfigurationKeys.ALLOW_LEADING_WILDCARD),
        )
        assertEquals(
            lCfg.get(LuceneStandardConfigHandler.ConfigurationKeys.PHRASE_SLOP),
            kCfg.get(StandardQueryConfigHandler.ConfigurationKeys.PHRASE_SLOP),
        )
        lCfg.set(LuceneStandardConfigHandler.ConfigurationKeys.FIELD_BOOST_MAP, mapOf("title" to 4.5f))
        kCfg.set(StandardQueryConfigHandler.ConfigurationKeys.FIELD_BOOST_MAP, mapOf("title" to 4.5f))
        lCfg.set(LuceneStandardConfigHandler.ConfigurationKeys.DATE_RESOLUTION, LuceneDateTools.Resolution.HOUR)
        kCfg.set(StandardQueryConfigHandler.ConfigurationKeys.DATE_RESOLUTION, DateTools.Resolution.HOUR)
        assertEquals(
            lCfg.getFieldConfig("title").get(LuceneStandardConfigHandler.ConfigurationKeys.BOOST),
            kCfg.getFieldConfig("title").get(StandardQueryConfigHandler.ConfigurationKeys.BOOST),
        )
        assertEquals(
            lCfg.getFieldConfig("title").get(LuceneStandardConfigHandler.ConfigurationKeys.DATE_RESOLUTION).name,
            kCfg.getFieldConfig("title").get(StandardQueryConfigHandler.ConfigurationKeys.DATE_RESOLUTION)!!.name,
        )

        // 4. QueryParserHelper + RemoveDeletedQueryNodesProcessor + NoChildOptimizationQueryNodeProcessor + QueryTreeBuilder
        val lHelper = LuceneQueryParserHelper(
            lCfg,
            LuceneSyntaxParser { q, fld ->
                if (q.toString() == "empty") LuceneBooleanQueryNode(listOf(LuceneDeletedQueryNode()))
                else LuceneFieldQueryNode(fld, q, 0, q.length)
            },
            LucenePipeline(lCfg).apply {
                add(LuceneRemoveDeletedProcessor())
                add(LuceneNoChildOptProcessor())
            },
            LuceneQueryTreeBuilder().apply {
                setBuilder(LuceneFieldQueryNode::class.java, LuceneQueryBuilder { n ->
                    val fn = n as LuceneFieldQueryNode
                    LuceneTermQuery(Term(fn.fieldAsString, fn.textAsString))
                })
                setBuilder(LuceneMatchNoDocsQueryNode::class.java, LuceneQueryBuilder { LuceneMatchNoDocsQuery() })
            },
        )
        val kHelper = QueryParserHelper(
            kCfg,
            SyntaxParser { q, fld ->
                if (q.toString() == "empty") BooleanQueryNode(listOf(DeletedQueryNode()))
                else FieldQueryNode(fld, q, 0, q.length)
            },
            QueryNodeProcessorPipeline(kCfg).apply {
                add(RemoveDeletedQueryNodesProcessor())
                add(NoChildOptimizationQueryNodeProcessor())
            },
            QueryTreeBuilder().apply {
                setBuilder(FieldQueryNode::class, QueryBuilder { n ->
                    val fn = n as FieldQueryNode
                    TermQuery(fn.getFieldAsString() ?: "", fn.getTextAsString())
                })
                setBuilder(MatchNoDocsQueryNode::class, QueryBuilder { com.oddlyclever.kucene.MatchNoDocsQuery })
            },
        )
        val lOut = lHelper.parse("hello", "body") as LuceneTermQuery
        val kOut = kHelper.parse("hello", "body") as TermQuery
        assertEquals(lOut.term.field(), kOut.field)
        assertEquals(lOut.term.text(), kOut.term)
        assertTrue(lHelper.parse("empty", "body") is LuceneMatchNoDocsQuery)
        assertTrue(kHelper.parse("empty", "body") === com.oddlyclever.kucene.MatchNoDocsQuery)
    }
}
