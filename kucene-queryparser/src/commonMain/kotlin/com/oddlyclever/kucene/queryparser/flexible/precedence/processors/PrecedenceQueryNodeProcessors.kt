package com.oddlyclever.kucene.queryparser.flexible.precedence.processors

import com.oddlyclever.kucene.queryparser.flexible.core.config.QueryConfigHandler
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.AndQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.BooleanQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.ModifierQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.ModifierQueryNode.Modifier
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.OrQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.QueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.processors.QueryNodeProcessorImpl
import com.oddlyclever.kucene.queryparser.flexible.standard.config.StandardQueryConfigHandler.ConfigurationKeys
import com.oddlyclever.kucene.queryparser.flexible.standard.config.StandardQueryConfigHandler.Operator
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.BooleanQuery2ModifierNodeProcessor
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.StandardQueryNodeProcessorPipeline

/**
 * Applies [Modifier.MOD_REQ] to children of [AndQueryNode]s (and default [BooleanQueryNode]s when
 * [ConfigurationKeys.DEFAULT_OPERATOR] is [Operator.AND]) while preserving nested boolean grouping,
 * matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.precedence.processors.BooleanModifiersQueryNodeProcessor`.
 */
public open class BooleanModifiersQueryNodeProcessor : QueryNodeProcessorImpl() {
    private val childrenBuffer: ArrayList<QueryNode> = ArrayList()
    private var usingAnd: Boolean = false

    override fun process(queryTree: QueryNode): QueryNode {
        val op = getQueryConfigHandler()?.get(ConfigurationKeys.DEFAULT_OPERATOR)
            ?: throw IllegalArgumentException(
                "StandardQueryConfigHandler.ConfigurationKeys.DEFAULT_OPERATOR should be set on the QueryConfigHandler",
            )
        usingAnd = op == Operator.AND
        return super.process(queryTree)
    }

    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode {
        if (node is AndQueryNode) {
            childrenBuffer.clear()
            for (child in node.getChildren().orEmpty()) {
                childrenBuffer.add(applyModifier(child, Modifier.MOD_REQ))
            }
            node.set(childrenBuffer)
        } else if (usingAnd && node is BooleanQueryNode && node !is OrQueryNode) {
            childrenBuffer.clear()
            for (child in node.getChildren().orEmpty()) {
                childrenBuffer.add(applyModifier(child, Modifier.MOD_REQ))
            }
            node.set(childrenBuffer)
        }
        return node
    }

    private fun applyModifier(node: QueryNode, mod: Modifier): QueryNode {
        if (node !is ModifierQueryNode) {
            return ModifierQueryNode(node, mod)
        }
        if (node.getModifier() == Modifier.MOD_NONE) {
            return ModifierQueryNode(node.getChild()!!, mod)
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children
}

/**
 * Processor pipeline enabling true boolean operator precedence (`NOT > AND > OR`), replacing
 * [BooleanQuery2ModifierNodeProcessor] with [BooleanModifiersQueryNodeProcessor], matching Apache
 * Lucene's
 * `org.apache.lucene.queryparser.flexible.precedence.processors.PrecedenceQueryNodeProcessorPipeline`.
 */
public open class PrecedenceQueryNodeProcessorPipeline(
    queryConfig: QueryConfigHandler? = null,
) : StandardQueryNodeProcessorPipeline(queryConfig) {
    init {
        var i = 0
        while (i < size) {
            if (this[i] is BooleanQuery2ModifierNodeProcessor) {
                removeAt(i)
                i--
            }
            i++
        }
        add(BooleanModifiersQueryNodeProcessor())
    }
}
