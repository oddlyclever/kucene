package com.oddlyclever.kucene.queryparser.flexible.core.builders

import com.oddlyclever.kucene.queryparser.flexible.core.QueryNodeException
import com.oddlyclever.kucene.queryparser.flexible.core.messages.QueryParserMessages
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.FieldableNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.QueryNode
import com.oddlyclever.kucene.queryparser.flexible.messages.MessageImpl
import kotlin.reflect.KClass

/**
 * Converts a [QueryNode] subtree into a domain object (typically a Lucene/Kucene `Query`), matching
 * Apache Lucene's `org.apache.lucene.queryparser.flexible.core.builders.QueryBuilder`.
 */
public fun interface QueryBuilder {
    /** Builds the target object represented by [queryNode]. */
    public fun build(queryNode: QueryNode): Any?
}

/**
 * Dispatcher traversing a [QueryNode] tree bottom-up and delegating node conversion to registered
 * field-name or node-class [QueryBuilder]s, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.core.builders.QueryTreeBuilder`.
 */
public open class QueryTreeBuilder : QueryBuilder {
    private val fieldNameBuilders = HashMap<String, QueryBuilder>()
    private val classBuilders = ArrayList<Pair<KClass<out QueryNode>, QueryBuilder>>()

    /** Registers [builder] for [FieldableNode]s targeting [fieldName]. */
    public fun setBuilder(fieldName: CharSequence, builder: QueryBuilder) {
        fieldNameBuilders[fieldName.toString()] = builder
    }

    /** Registers [builder] for nodes whose runtime type matches [queryNodeClass]. */
    public fun setBuilder(queryNodeClass: KClass<out QueryNode>, builder: QueryBuilder) {
        val idx = classBuilders.indexOfFirst { it.first == queryNodeClass }
        if (idx >= 0) {
            classBuilders[idx] = queryNodeClass to builder
        } else {
            classBuilders.add(queryNodeClass to builder)
        }
    }

    private fun process(node: QueryNode) {
        val children = node.getChildren()
        if (children != null) {
            for (child in children) {
                process(child)
            }
        }
        val builder = getBuilder(node)
            ?: throw QueryNodeException(MessageImpl(QueryParserMessages.LUCENE_QUERY_CONVERSION_ERROR, node.toString()))
        val obj = builder.build(node)
        if (obj != null) {
            node.setTag(QUERY_TREE_BUILDER_TAGID, obj)
        }
    }

    protected open fun getBuilder(node: QueryNode): QueryBuilder? {
        if (node is FieldableNode) {
            val fld = node.getField()?.toString()
            if (fld != null) {
                fieldNameBuilders[fld]?.let { return it }
            }
        }
        // Exact class match takes priority; otherwise scan reverse registration order for assignable superclasses/interfaces.
        for ((cls, builder) in classBuilders) {
            if (cls == node::class) return builder
        }
        for (i in classBuilders.indices.reversed()) {
            val (cls, builder) = classBuilders[i]
            if (cls.isInstance(node)) return builder
        }
        return null
    }

    override fun build(queryNode: QueryNode): Any? {
        process(queryNode)
        return queryNode.getTag(QUERY_TREE_BUILDER_TAGID)
    }

    public companion object {
        /** Tag key storing built objects on visited [QueryNode]s (`"QueryTreeBuilder"`). */
        public const val QUERY_TREE_BUILDER_TAGID: String = "QueryTreeBuilder"
    }
}
