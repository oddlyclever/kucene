package com.oddlyclever.kucene.queryparser.flexible.standard.builders

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.DoubleRangeQuery
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.LongRangeQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MatchNoDocsQuery
import com.oddlyclever.kucene.MultiPhraseQuery
import com.oddlyclever.kucene.MultiTermRewrite
import com.oddlyclever.kucene.MultiTermScoringQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.queryparser.PointsType
import com.oddlyclever.kucene.queryparser.flexible.core.builders.QueryBuilder
import com.oddlyclever.kucene.queryparser.flexible.core.builders.QueryTreeBuilder
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.AnyQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.BooleanQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.BoostQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.FieldQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.FuzzyQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.GroupQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.MatchAllDocsQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.MatchNoDocsQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.ModifierQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.ModifierQueryNode.Modifier
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.PhraseSlopQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.QueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.SlopQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.TokenizedPhraseQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.IntervalQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.MinShouldMatchNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.PointQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.PointRangeQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.PrefixWildcardQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.RegexpQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.SynonymQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.TermRangeQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.WildcardQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.MultiTermRewriteMethodProcessor
import kotlin.math.nextDown
import kotlin.math.nextUp

/**
 * Typed [QueryBuilder] producing Kucene [Query] objects for standard query AST nodes, matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.standard.builders.StandardQueryBuilder`.
 */
public fun interface StandardQueryBuilder : QueryBuilder {
    override fun build(queryNode: QueryNode): Query?
}

internal fun maybeApplyRewrite(node: QueryNode, query: Query): Query {
    if (query is MultiTermScoringQuery) return query
    val rewrite = node.getTag(MultiTermRewriteMethodProcessor.TAG_ID) as? MultiTermRewrite ?: return query
    return MultiTermScoringQuery(query, rewrite)
}

internal fun modifierToOccur(mod: Modifier): Occur = when (mod) {
    Modifier.MOD_REQ -> Occur.Must
    Modifier.MOD_NOT -> Occur.MustNot
    Modifier.MOD_NONE -> Occur.Should
}

/**
 * Builds a [BooleanQuery] with `minimumNumberShouldMatch` from an [AnyQueryNode], matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.standard.builders.AnyQueryNodeBuilder`.
 */
public open class AnyQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): BooleanQuery {
        val andNode = queryNode as AnyQueryNode
        val clauses = ArrayList<BooleanClause>()
        for (child in andNode.getChildren().orEmpty()) {
            val q = child.getTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID) as? Query ?: continue
            clauses.add(BooleanClause(q, Occur.Should))
        }
        return BooleanQuery(clauses, minimumNumberShouldMatch = andNode.getMinimumMatchingElements())
    }
}

/**
 * Builds a [BooleanQuery] from a [BooleanQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.BooleanQueryNodeBuilder`.
 */
public open class BooleanQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): BooleanQuery {
        val boolNode = queryNode as BooleanQueryNode
        val clauses = ArrayList<BooleanClause>()
        for (child in boolNode.getChildren().orEmpty()) {
            val q = child.getTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID) as? Query ?: continue
            val occur = if (child is ModifierQueryNode) modifierToOccur(child.getModifier()) else Occur.Should
            clauses.add(BooleanClause(q, occur))
        }
        return BooleanQuery(clauses)
    }
}

/**
 * Builds a [BoostQuery] from a [BoostQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.BoostQueryNodeBuilder`.
 */
public open class BoostQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): Query? {
        val boostNode = queryNode as BoostQueryNode
        val child = boostNode.getChild() ?: return null
        val q = child.getTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID) as? Query ?: return null
        return BoostQuery(q, boostNode.getValue())
    }
}

/**
 * No-op marker builder for [PointQueryNode] children whose parent [PointRangeQueryNodeBuilder] builds
 * the range query directly, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.DummyQueryNodeBuilder`.
 */
public open class DummyQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): TermQuery? = null
}

/**
 * Builds a [TermQuery] from a [FieldQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.FieldQueryNodeBuilder`.
 */
public open class FieldQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): TermQuery {
        val fieldNode = queryNode as FieldQueryNode
        return TermQuery(fieldNode.getFieldAsString() ?: "", fieldNode.getTextAsString())
    }
}

/**
 * Builds a [FuzzyQuery] from a [FuzzyQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.FuzzyQueryNodeBuilder`.
 */
public open class FuzzyQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): FuzzyQuery {
        val fuzzyNode = queryNode as FuzzyQueryNode
        val text = fuzzyNode.getTextAsString()
        var cpCount = 0
        var i = 0
        while (i < text.length) {
            val c = text[i++]
            if (c.isHighSurrogate() && i < text.length && text[i].isLowSurrogate()) i++
            cpCount++
        }
        val maxEdits = FuzzyQuery.floatToEdits(fuzzyNode.getMinSimilarity(), cpCount)
        return FuzzyQuery(
            field = fuzzyNode.getFieldAsString() ?: "",
            term = text,
            maxEdits = maxEdits,
            prefixLength = fuzzyNode.getPrefixLength(),
        )
    }
}

/**
 * Unwraps the inner query built for a [GroupQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.GroupQueryNodeBuilder`.
 */
public open class GroupQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): Query? {
        val groupNode = queryNode as GroupQueryNode
        return groupNode.getChild()?.getTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID) as? Query
    }
}

/**
 * Builds an [IntervalQuery][com.oddlyclever.kucene.IntervalQuery] from an [IntervalQueryNode],
 * matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.IntervalQueryNodeBuilder`.
 */
public open class IntervalQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): Query = (queryNode as IntervalQueryNode).getQuery()
}

/**
 * Builds [MatchAllDocsQuery] from a [MatchAllDocsQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.MatchAllDocsQueryNodeBuilder`.
 */
public open class MatchAllDocsQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): MatchAllDocsQuery = MatchAllDocsQuery
}

/**
 * Builds [MatchNoDocsQuery] from a [MatchNoDocsQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.MatchNoDocsQueryNodeBuilder`.
 */
public open class MatchNoDocsQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): MatchNoDocsQuery = MatchNoDocsQuery
}

/**
 * Builds a [BooleanQuery] enforcing `minimumNumberShouldMatch` from a [MinShouldMatchNode],
 * matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.MinShouldMatchNodeBuilder`.
 */
public open class MinShouldMatchNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): Query {
        val mmNode = queryNode as MinShouldMatchNode
        val groupChild = queryNode.getChildren()?.firstOrNull() ?: mmNode.groupQueryNode
        val q = groupChild.getTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID) as? Query
        return when (q) {
            is BooleanQuery -> q.copy(minimumNumberShouldMatch = mmNode.minShouldMatch)
            null -> MatchNoDocsQuery
            else -> BooleanQuery(listOf(BooleanClause(q, Occur.Should)), minimumNumberShouldMatch = mmNode.minShouldMatch)
        }
    }
}

/**
 * Extracts the wrapped query for a [ModifierQueryNode] (modifiers are consumed by the enclosing
 * [BooleanQueryNodeBuilder]), matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.ModifierQueryNodeBuilder`.
 */
public open class ModifierQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): Query? {
        val modNode = queryNode as ModifierQueryNode
        return modNode.getChild()?.getTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID) as? Query
    }
}

/**
 * Builds a [MultiPhraseQuery] from a [MultiPhraseQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.MultiPhraseQueryNodeBuilder`.
 */
public open class MultiPhraseQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): MultiPhraseQuery {
        val mpqNode = queryNode as MultiPhraseQueryNode
        val children = mpqNode.getChildren().orEmpty()
        if (children.isEmpty()) {
            return MultiPhraseQuery(field = "", termArrays = emptyList())
        }
        var field = ""
        val termArrays = ArrayList<MutableList<String>>()
        val positions = ArrayList<Int>()
        var currentPos = -1

        for (child in children) {
            val fqn = child as? FieldQueryNode ?: continue
            if (field.isEmpty()) field = fqn.getFieldAsString() ?: ""
            val inc = fqn.getPositionIncrement()
            if (termArrays.isEmpty()) {
                currentPos = if (inc > 0) inc - 1 else 0
                termArrays.add(mutableListOf(fqn.getTextAsString()))
                positions.add(currentPos)
            } else if (inc == 0) {
                termArrays.last().add(fqn.getTextAsString())
            } else {
                currentPos += inc
                termArrays.add(mutableListOf(fqn.getTextAsString()))
                positions.add(currentPos)
            }
        }
        return MultiPhraseQuery(field = field, termArrays = termArrays, slop = 0, positions = positions)
    }
}

/**
 * Builds a [PhraseQuery] from a [TokenizedPhraseQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.PhraseQueryNodeBuilder`.
 */
public open class PhraseQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): Query {
        val phraseNode = queryNode as TokenizedPhraseQueryNode
        val children = phraseNode.getChildren().orEmpty()
        if (children.isEmpty()) {
            return MatchNoDocsQuery
        }
        var field = ""
        val terms = ArrayList<String>(children.size)
        val positions = ArrayList<Int>(children.size)
        var pos = -1

        for (child in children) {
            val fqn = child as? FieldQueryNode ?: continue
            if (field.isEmpty()) field = fqn.getFieldAsString() ?: ""
            val inc = fqn.getPositionIncrement().coerceAtLeast(if (terms.isEmpty()) 1 else 0)
            pos = if (terms.isEmpty()) {
                (inc - 1).coerceAtLeast(0)
            } else {
                pos + inc
            }
            terms.add(fqn.getTextAsString())
            positions.add(pos)
        }
        if (terms.isEmpty()) return MatchNoDocsQuery
        return PhraseQuery(field = field, terms = terms, slop = 0, positions = positions)
    }
}

/**
 * Builds numeric point queries ([LongRangeQuery] / [DoubleRangeQuery]) from [PointRangeQueryNode]s,
 * matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.PointRangeQueryNodeBuilder`.
 */
public open class PointRangeQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): Query {
        val rangeNode = queryNode as PointRangeQueryNode
        val lower = rangeNode.getLowerBound()?.getValue()
        val upper = rangeNode.getUpperBound()?.getValue()
        val field = rangeNode.getField()?.toString() ?: ""
        val includeLower = rangeNode.isLowerInclusive()
        val includeUpper = rangeNode.isUpperInclusive()

        return when (rangeNode.getPointsConfig().type) {
            PointsType.Int -> {
                val loRaw = lower?.toInt()
                val hiRaw = upper?.toInt()
                val lo = when {
                    loRaw == null -> Int.MIN_VALUE
                    includeLower -> loRaw
                    loRaw == Int.MAX_VALUE -> return MatchNoDocsQuery
                    else -> loRaw + 1
                }
                val hi = when {
                    hiRaw == null -> Int.MAX_VALUE
                    includeUpper -> hiRaw
                    hiRaw == Int.MIN_VALUE -> return MatchNoDocsQuery
                    else -> hiRaw - 1
                }
                if (lo > hi) MatchNoDocsQuery else LongRangeQuery(field, lo.toLong(), hi.toLong())
            }
            PointsType.Long -> {
                val loRaw = lower?.toLong()
                val hiRaw = upper?.toLong()
                val lo = when {
                    loRaw == null -> Long.MIN_VALUE
                    includeLower -> loRaw
                    loRaw == Long.MAX_VALUE -> return MatchNoDocsQuery
                    else -> loRaw + 1L
                }
                val hi = when {
                    hiRaw == null -> Long.MAX_VALUE
                    includeUpper -> hiRaw
                    hiRaw == Long.MIN_VALUE -> return MatchNoDocsQuery
                    else -> hiRaw - 1L
                }
                if (lo > hi) MatchNoDocsQuery else LongRangeQuery(field, lo, hi)
            }
            PointsType.Float -> {
                val loRaw = lower?.toFloat()
                val hiRaw = upper?.toFloat()
                val lo = when {
                    loRaw == null -> Float.NEGATIVE_INFINITY
                    includeLower -> loRaw
                    else -> floatNextUp(loRaw)
                }
                val hi = when {
                    hiRaw == null -> Float.POSITIVE_INFINITY
                    includeUpper -> hiRaw
                    else -> floatNextDown(hiRaw)
                }
                if (lo > hi) MatchNoDocsQuery else DoubleRangeQuery(field, lo.toDouble(), hi.toDouble())
            }
            PointsType.Double -> {
                val loRaw = lower?.toDouble()
                val hiRaw = upper?.toDouble()
                val lo = when {
                    loRaw == null -> Double.NEGATIVE_INFINITY
                    includeLower -> loRaw
                    else -> loRaw.nextUp()
                }
                val hi = when {
                    hiRaw == null -> Double.POSITIVE_INFINITY
                    includeUpper -> hiRaw
                    else -> hiRaw.nextDown()
                }
                if (lo > hi) MatchNoDocsQuery else DoubleRangeQuery(field, lo, hi)
            }
        }
    }

    private companion object {
        private fun floatNextUp(v: Float): Float = when {
            v.isNaN() || v == Float.POSITIVE_INFINITY -> v
            v == 0.0f -> Float.fromBits(1)
            else -> Float.fromBits(if (v > 0.0f) v.toBits() + 1 else v.toBits() - 1)
        }

        private fun floatNextDown(v: Float): Float = -floatNextUp(-v)
    }
}

/**
 * Builds a [PrefixQuery] from a [PrefixWildcardQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.PrefixWildcardQueryNodeBuilder`.
 */
public open class PrefixWildcardQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): PrefixQuery {
        val node = queryNode as PrefixWildcardQueryNode
        val raw = node.getTextAsString()
        val prefix = if (raw.endsWith('*')) raw.dropLast(1) else raw
        val q = PrefixQuery(node.getFieldAsString() ?: "", prefix)
        return q
    }
}

/**
 * Builds a [RegexpQuery] from a [RegexpQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.RegexpQueryNodeBuilder`.
 */
public open class RegexpQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): RegexpQuery {
        val node = queryNode as RegexpQueryNode
        return RegexpQuery(node.getFieldAsString() ?: "", node.getText()?.toString() ?: "")
    }
}

/**
 * Applies phrase slop from a [SlopQueryNode] or [PhraseSlopQueryNode] onto the built child query,
 * matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.SlopQueryNodeBuilder`.
 */
public open class SlopQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): Query? {
        val child: QueryNode?
        val slop: Int
        when (queryNode) {
            is SlopQueryNode -> {
                child = queryNode.getChild()
                slop = queryNode.getValue()
            }
            is PhraseSlopQueryNode -> {
                child = queryNode.getChild()
                slop = queryNode.getValue()
            }
            else -> return null
        }
        val built = child?.getTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID) as? Query ?: return null
        return applySlop(built, slop)
    }

    private fun applySlop(query: Query, slop: Int): Query = when (query) {
        is PhraseQuery -> query.copy(slop = slop)
        is MultiPhraseQuery -> query.copy(slop = slop)
        is BoostQuery -> query.copy(query = applySlop(query.query, slop))
        else -> query
    }
}

/**
 * Builds a disjunction [BooleanQuery] across co-occurring terms in a [SynonymQueryNode], matching
 * Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.SynonymQueryNodeBuilder`.
 */
public open class SynonymQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): Query {
        val synNode = queryNode as SynonymQueryNode
        val clauses = ArrayList<BooleanClause>()
        for (child in synNode.getChildren().orEmpty()) {
            val q = child.getTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID) as? Query ?: continue
            clauses.add(BooleanClause(q, Occur.Should))
        }
        return BooleanQuery(clauses)
    }
}

/**
 * Builds a [TermRangeQuery] from a [TermRangeQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.TermRangeQueryNodeBuilder`.
 */
public open class TermRangeQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): TermRangeQuery {
        val rangeNode = queryNode as TermRangeQueryNode
        val field = rangeNode.getField()?.toString() ?: ""
        val lower = rangeNode.getLowerBound()?.getTextAsString()?.ifEmpty { null }
        val upper = rangeNode.getUpperBound()?.getTextAsString()?.ifEmpty { null }
        return TermRangeQuery(
            field = field,
            lowerTerm = lower,
            upperTerm = upper,
            includeLower = rangeNode.isLowerInclusive(),
            includeUpper = rangeNode.isUpperInclusive(),
        )
    }
}

/**
 * Builds a [WildcardQuery] from a [WildcardQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.WildcardQueryNodeBuilder`.
 */
public open class WildcardQueryNodeBuilder : StandardQueryBuilder {
    override fun build(queryNode: QueryNode): WildcardQuery {
        val node = queryNode as WildcardQueryNode
        return WildcardQuery(node.getFieldAsString() ?: "", node.getTextAsString())
    }
}

/**
 * Root builder dispatching every standard flexible AST node type to its corresponding
 * [StandardQueryBuilder], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.builders.StandardQueryTreeBuilder`.
 */
public open class StandardQueryTreeBuilder : QueryTreeBuilder(), StandardQueryBuilder {
    init {
        setBuilder(GroupQueryNode::class, GroupQueryNodeBuilder())
        setBuilder(FieldQueryNode::class, FieldQueryNodeBuilder())
        setBuilder(BooleanQueryNode::class, BooleanQueryNodeBuilder())
        setBuilder(AnyQueryNode::class, AnyQueryNodeBuilder())
        setBuilder(FuzzyQueryNode::class, FuzzyQueryNodeBuilder())
        setBuilder(PointQueryNode::class, DummyQueryNodeBuilder())
        setBuilder(PointRangeQueryNode::class, PointRangeQueryNodeBuilder())
        setBuilder(BoostQueryNode::class, BoostQueryNodeBuilder())
        setBuilder(ModifierQueryNode::class, ModifierQueryNodeBuilder())
        setBuilder(WildcardQueryNode::class, WildcardQueryNodeBuilder())
        setBuilder(TokenizedPhraseQueryNode::class, PhraseQueryNodeBuilder())
        setBuilder(MatchNoDocsQueryNode::class, MatchNoDocsQueryNodeBuilder())
        setBuilder(PrefixWildcardQueryNode::class, PrefixWildcardQueryNodeBuilder())
        setBuilder(TermRangeQueryNode::class, TermRangeQueryNodeBuilder())
        setBuilder(RegexpQueryNode::class, RegexpQueryNodeBuilder())
        setBuilder(SlopQueryNode::class, SlopQueryNodeBuilder())
        setBuilder(PhraseSlopQueryNode::class, SlopQueryNodeBuilder())
        setBuilder(SynonymQueryNode::class, SynonymQueryNodeBuilder())
        setBuilder(MultiPhraseQueryNode::class, MultiPhraseQueryNodeBuilder())
        setBuilder(MatchAllDocsQueryNode::class, MatchAllDocsQueryNodeBuilder())
        setBuilder(MinShouldMatchNode::class, MinShouldMatchNodeBuilder())
        setBuilder(IntervalQueryNode::class, IntervalQueryNodeBuilder())
    }

    override fun build(queryNode: QueryNode): Query? =
        super.build(queryNode) as? Query

    override fun getBuilder(node: QueryNode): QueryBuilder? {
        val base = super.getBuilder(node) ?: return null
        if (node is PrefixWildcardQueryNode || node is WildcardQueryNode || node is TermRangeQueryNode || node is RegexpQueryNode) {
            if (node.containsTag(MultiTermRewriteMethodProcessor.TAG_ID)) {
                return QueryBuilder { qn ->
                    val built = base.build(qn) as? Query ?: return@QueryBuilder null
                    maybeApplyRewrite(qn, built)
                }
            }
        }
        return base
    }
}
