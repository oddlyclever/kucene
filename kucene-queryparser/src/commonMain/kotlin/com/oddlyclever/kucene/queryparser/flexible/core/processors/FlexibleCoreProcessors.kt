package com.oddlyclever.kucene.queryparser.flexible.core.processors

import com.oddlyclever.kucene.queryparser.flexible.core.config.QueryConfigHandler
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.BooleanQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.BoostQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.DeletedQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.MatchNoDocsQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.ModifierQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.QueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.TokenizedPhraseQueryNode

/**
 * Transforms or validates a [QueryNode] syntax tree prior to query building, matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.core.processors.QueryNodeProcessor`.
 */
public interface QueryNodeProcessor {
    /** Processes [queryTree] and returns the updated [QueryNode] root. */
    public fun process(queryTree: QueryNode): QueryNode

    /** Associates [queryConfigHandler] with this processor. */
    public fun setQueryConfigHandler(queryConfigHandler: QueryConfigHandler?)

    /** Returns the active [QueryConfigHandler], or `null` if unset. */
    public fun getQueryConfigHandler(): QueryConfigHandler?
}

/**
 * Abstract depth-first [QueryNodeProcessor] template offering pre-order, child-traversal, and
 * post-order hooks, matching Apache Lucene's `QueryNodeProcessorImpl`.
 */
public abstract class QueryNodeProcessorImpl(
    private var queryConfig: QueryConfigHandler? = null,
) : QueryNodeProcessor {
    override fun process(queryTree: QueryNode): QueryNode = processIteration(queryTree)

    protected open fun processIteration(queryTree: QueryNode): QueryNode {
        var node = preProcessNode(queryTree)
        processChildren(node)
        node = postProcessNode(node)
        return node
    }

    protected open fun processChildren(queryTree: QueryNode) {
        val children = queryTree.getChildren() ?: return
        if (children.isEmpty()) return
        val newChildren = ArrayList<QueryNode>(children.size)
        for (child in children) {
            val processed = processIteration(child)
            newChildren.add(processed)
        }
        val ordered = setChildrenOrder(newChildren)
        queryTree.set(ordered)
    }

    /** Hook invoked before visiting [node]'s children. */
    protected abstract fun preProcessNode(node: QueryNode): QueryNode

    /** Hook invoked after visiting [node]'s children. */
    protected abstract fun postProcessNode(node: QueryNode): QueryNode

    /** Hook returning ordered [children] before re-attaching to the parent node. */
    protected abstract fun setChildrenOrder(children: List<QueryNode>): List<QueryNode>

    override fun setQueryConfigHandler(queryConfigHandler: QueryConfigHandler?) {
        queryConfig = queryConfigHandler
    }

    override fun getQueryConfigHandler(): QueryConfigHandler? = queryConfig
}

/**
 * Sequential list of [QueryNodeProcessor] stages propagating a shared [QueryConfigHandler], matching
 * Apache Lucene's `QueryNodeProcessorPipeline`.
 */
public open class QueryNodeProcessorPipeline(
    private var queryConfig: QueryConfigHandler? = null,
    private val processors: MutableList<QueryNodeProcessor> = ArrayList(),
) : QueryNodeProcessor, MutableList<QueryNodeProcessor> by processors {
    override fun getQueryConfigHandler(): QueryConfigHandler? = queryConfig

    override fun setQueryConfigHandler(queryConfigHandler: QueryConfigHandler?) {
        queryConfig = queryConfigHandler
        for (processor in processors) {
            processor.setQueryConfigHandler(queryConfigHandler)
        }
    }

    override fun process(queryTree: QueryNode): QueryNode {
        var current = queryTree
        for (processor in processors) {
            current = processor.process(current)
        }
        return current
    }

    override fun add(element: QueryNodeProcessor): Boolean {
        element.setQueryConfigHandler(queryConfig)
        return processors.add(element)
    }
}

/**
 * Replaces composite nodes whose children were eliminated with [MatchNoDocsQueryNode], matching
 * Apache Lucene's `NoChildOptimizationQueryNodeProcessor`.
 */
public open class NoChildOptimizationQueryNodeProcessor : QueryNodeProcessorImpl() {
    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode {
        if (node is BooleanQueryNode || node is BoostQueryNode || node is TokenizedPhraseQueryNode || node is ModifierQueryNode) {
            val children = node.getChildren()
            if (children.isNullOrEmpty()) return MatchNoDocsQueryNode()
            for (child in children) {
                if (child !is DeletedQueryNode) return node
            }
            return MatchNoDocsQueryNode()
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children
}

/**
 * Prunes [DeletedQueryNode] children from composite AST nodes (substituting [MatchNoDocsQueryNode]
 * when all nodes disappear), matching Apache Lucene's `RemoveDeletedQueryNodesProcessor`.
 */
public open class RemoveDeletedQueryNodesProcessor : QueryNodeProcessorImpl() {
    override fun process(queryTree: QueryNode): QueryNode {
        val processed = super.process(queryTree)
        if (processed is DeletedQueryNode && processed !is MatchNoDocsQueryNode) {
            return MatchNoDocsQueryNode()
        }
        return processed
    }

    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode = node

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> {
        var hasDeleted = false
        for (child in children) {
            if (child is DeletedQueryNode) {
                hasDeleted = true
                break
            }
        }
        if (!hasDeleted) return children
        val filtered = ArrayList<QueryNode>(children.size)
        for (child in children) {
            if (child !is DeletedQueryNode) {
                filtered.add(child)
            }
        }
        return filtered
    }
}
