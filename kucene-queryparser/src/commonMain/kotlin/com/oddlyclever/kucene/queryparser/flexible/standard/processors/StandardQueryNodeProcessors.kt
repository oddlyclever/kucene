package com.oddlyclever.kucene.queryparser.flexible.standard.processors

import com.oddlyclever.kucene.DateTools
import com.oddlyclever.kucene.lowercaseLikeLucene
import com.oddlyclever.kucene.queryparser.endOfDay
import com.oddlyclever.kucene.queryparser.parseShortDate
import com.oddlyclever.kucene.queryparser.defaultLocale
import kotlinx.datetime.TimeZone
import com.oddlyclever.kucene.queryparser.PointsType
import com.oddlyclever.kucene.queryparser.analyzerFoldsCase
import com.oddlyclever.kucene.queryparser.flexible.core.QueryNodeException
import com.oddlyclever.kucene.queryparser.flexible.core.QueryNodeParseException
import com.oddlyclever.kucene.queryparser.flexible.core.config.QueryConfigHandler
import com.oddlyclever.kucene.queryparser.flexible.core.messages.QueryParserMessages
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.AndQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.BooleanQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.BoostQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.FieldQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.FieldableNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.FuzzyQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.GroupQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.MatchAllDocsQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.MatchNoDocsQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.ModifierQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.ModifierQueryNode.Modifier
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.NoTokenFoundQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.OrQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.QueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.RangeQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.SlopQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.TokenizedPhraseQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.processors.NoChildOptimizationQueryNodeProcessor
import com.oddlyclever.kucene.queryparser.flexible.core.processors.QueryNodeProcessor
import com.oddlyclever.kucene.queryparser.flexible.core.processors.QueryNodeProcessorImpl
import com.oddlyclever.kucene.queryparser.flexible.core.processors.QueryNodeProcessorPipeline
import com.oddlyclever.kucene.queryparser.flexible.core.processors.RemoveDeletedQueryNodesProcessor
import com.oddlyclever.kucene.queryparser.flexible.core.util.UnescapedCharSequence
import com.oddlyclever.kucene.queryparser.flexible.messages.MessageImpl
import com.oddlyclever.kucene.queryparser.flexible.standard.config.StandardQueryConfigHandler
import com.oddlyclever.kucene.queryparser.flexible.standard.config.StandardQueryConfigHandler.ConfigurationKeys
import com.oddlyclever.kucene.queryparser.flexible.standard.config.StandardQueryConfigHandler.Operator
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.AbstractRangeQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.BooleanModifierNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.IntervalQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.PointQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.PointRangeQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.PrefixWildcardQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.RegexpQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.SynonymQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.TermRangeQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.WildcardQueryNode
import com.oddlyclever.kucene.queryparser.flexible.standard.parser.EscapeQuerySyntaxImpl

/**
 * Converts unescaped `*`/`?` [FieldQueryNode]s into [WildcardQueryNode] or
 * [PrefixWildcardQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.processors.WildcardQueryNodeProcessor`.
 */
public open class WildcardQueryNodeProcessor : QueryNodeProcessorImpl() {
    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode {
        if (node is FieldQueryNode || node is FuzzyQueryNode) {
            val fqn = node as FieldQueryNode
            var text = fqn.getText() ?: return node
            if (fqn.getParent() is TermRangeQueryNode || fqn is QuotedFieldQueryNode || text.isEmpty()) {
                return node
            }
            if (fqn.getField()?.toString() == "*" && text.toString() == "*") {
                return node
            }
            if (isWildcard(text)) {
                val analyzer = getQueryConfigHandler()?.get(ConfigurationKeys.ANALYZER)
                val fieldStr = fqn.getFieldAsString() ?: ""
                if (analyzer != null && analyzerFoldsCase(analyzer, fieldStr)) {
                    text = normalizePreservingEscapes(text)
                }
                return if (isPrefixWildcard(text)) {
                    PrefixWildcardQueryNode(fqn.getField(), text, fqn.getBegin(), fqn.getEnd())
                } else {
                    WildcardQueryNode(fqn.getField(), text, fqn.getBegin(), fqn.getEnd())
                }
            }
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children

    private fun normalizePreservingEscapes(text: CharSequence): CharSequence {
        val raw = text.toString()
        val lowered = lowercaseLikeLucene(raw)
        if (text is UnescapedCharSequence && lowered.length == text.length) {
            val flags = BooleanArray(lowered.length) { text.wasEscaped(it) }
            return UnescapedCharSequence(lowered.toCharArray(), flags, 0, lowered.length)
        }
        return lowered
    }

    private fun isWildcard(text: CharSequence): Boolean {
        for (i in text.length - 1 downTo 0) {
            val ch = text[i]
            if ((ch == '*' || ch == '?') && !UnescapedCharSequence.wasEscaped(text, i)) {
                return true
            }
        }
        return false
    }

    private fun isPrefixWildcard(text: CharSequence): Boolean {
        if (text.length <= 1 || !isWildcard(text)) return false
        if (text[text.length - 1] != '*' || UnescapedCharSequence.wasEscaped(text, text.length - 1)) return false
        for (i in 0 until text.length) {
            if (text[i] == '?' && !UnescapedCharSequence.wasEscaped(text, i)) return false
            if (text[i] == '*' && !UnescapedCharSequence.wasEscaped(text, i)) {
                return i == text.length - 1
            }
        }
        return false
    }
}

/**
 * Expands [FieldableNode]s lacking an explicit field across configured
 * [ConfigurationKeys.MULTI_FIELDS], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.processors.MultiFieldQueryNodeProcessor`.
 */
public open class MultiFieldQueryNodeProcessor : QueryNodeProcessorImpl() {
    private var processChildrenFlag: Boolean = true

    override fun processChildren(queryTree: QueryNode) {
        if (processChildrenFlag) {
            super.processChildren(queryTree)
        } else {
            processChildrenFlag = true
        }
    }

    override fun preProcessNode(node: QueryNode): QueryNode {
        if (node is FieldableNode) {
            processChildrenFlag = false
            if (node.getField() == null) {
                val fields = getQueryConfigHandler()?.get(ConfigurationKeys.MULTI_FIELDS)
                    ?: throw IllegalArgumentException(
                        "StandardQueryConfigHandler.ConfigurationKeys.MULTI_FIELDS should be set on the QueryConfigHandler",
                    )
                if (fields.isNotEmpty()) {
                    node.setField(fields[0])
                    if (fields.size == 1) {
                        return node
                    }
                    val children = ArrayList<QueryNode>(fields.size)
                    children.add(node)
                    for (i in 1 until fields.size) {
                        val cloned = node.cloneTree() as FieldableNode
                        cloned.setField(fields[i])
                        children.add(cloned)
                    }
                    return GroupQueryNode(OrQueryNode(children))
                }
            }
        }
        return node
    }

    override fun postProcessNode(node: QueryNode): QueryNode = node

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children
}

/**
 * Normalizes [FuzzyQueryNode] terms and applies [ConfigurationKeys.FUZZY_CONFIG] defaults, matching
 * Apache Lucene's `org.apache.lucene.queryparser.flexible.standard.processors.FuzzyQueryNodeProcessor`.
 */
public open class FuzzyQueryNodeProcessor : QueryNodeProcessorImpl() {
    override fun preProcessNode(node: QueryNode): QueryNode {
        if (node is FuzzyQueryNode) {
            val config = getQueryConfigHandler()
            val analyzer = config?.get(ConfigurationKeys.ANALYZER)
            if (analyzer != null && analyzerFoldsCase(analyzer, node.getFieldAsString() ?: "")) {
                node.setText(lowercaseLikeLucene(node.getTextAsString()))
            }
            val fuzzyConfig = config?.get(ConfigurationKeys.FUZZY_CONFIG)
            if (fuzzyConfig != null) {
                node.setPrefixLength(fuzzyConfig.getPrefixLength())
                if (node.getMinSimilarity() < 0f) {
                    node.setMinSimilarity(fuzzyConfig.getMinSimilarity())
                }
            } else if (node.getMinSimilarity() < 0f) {
                throw IllegalArgumentException("No FUZZY_CONFIG set in the config")
            }
        }
        return node
    }

    override fun postProcessNode(node: QueryNode): QueryNode = node

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children
}

/**
 * Normalizes [RegexpQueryNode] patterns according to [ConfigurationKeys.ANALYZER], matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.standard.processors.RegexpQueryNodeProcessor`.
 */
public open class RegexpQueryNodeProcessor : QueryNodeProcessorImpl() {
    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode {
        if (node is RegexpQueryNode) {
            val analyzer = getQueryConfigHandler()?.get(ConfigurationKeys.ANALYZER)
            if (analyzer != null && analyzerFoldsCase(analyzer, node.getFieldAsString() ?: "")) {
                node.setText(lowercaseLikeLucene(node.getText()?.toString() ?: ""))
            }
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children
}

/**
 * Converts `*:*` [FieldQueryNode]s into [MatchAllDocsQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.processors.MatchAllDocsQueryNodeProcessor`.
 */
public open class MatchAllDocsQueryNodeProcessor : QueryNodeProcessorImpl() {
    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode {
        if (node is FieldQueryNode) {
            if (node.getFieldAsString() == "*" && node.getTextAsString() == "*") {
                return MatchAllDocsQueryNode()
            }
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children
}

/**
 * Converts unescaped `*` range endpoints into empty bounds representing open ends, matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.standard.processors.OpenRangeQueryNodeProcessor`.
 */
public open class OpenRangeQueryNodeProcessor : QueryNodeProcessorImpl() {
    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode {
        if (node is TermRangeQueryNode) {
            val lowerNode = node.getLowerBound()
            val upperNode = node.getUpperBound()
            val lowerText = lowerNode?.getText()
            val upperText = upperNode?.getText()
            if (lowerNode != null && lowerText != null &&
                OPEN_RANGE_TOKEN == lowerNode.getTextAsString() &&
                !UnescapedCharSequence.wasEscaped(lowerText, 0)
            ) {
                lowerNode.setText("")
            }
            if (upperNode != null && upperText != null &&
                OPEN_RANGE_TOKEN == upperNode.getTextAsString() &&
                !UnescapedCharSequence.wasEscaped(upperText, 0)
            ) {
                upperNode.setText("")
            }
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children

    public companion object {
        /** Open-ended range token marker (`"*"`). */
        public const val OPEN_RANGE_TOKEN: String = "*"
    }
}

/**
 * Converts exact [FieldQueryNode]s for numeric point fields (`ConfigurationKeys.POINTS_CONFIG`) into
 * single-value inclusive [PointRangeQueryNode]s, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.processors.PointQueryNodeProcessor`.
 */
public open class PointQueryNodeProcessor : QueryNodeProcessorImpl() {
    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode {
        if (node is FieldQueryNode && node !is WildcardQueryNode && node !is FuzzyQueryNode && node.getParent() !is RangeQueryNode<*>) {
            val config = getQueryConfigHandler() ?: return node
            val fieldName = node.getFieldAsString() ?: return node
            val fieldConfig = config.getFieldConfig(fieldName) ?: return node
            val pointsConfig = fieldConfig.get(ConfigurationKeys.POINTS_CONFIG) ?: return node
            val text = node.getTextAsString()
            if (text.isEmpty()) {
                throw QueryNodeParseException(
                    MessageImpl(QueryParserMessages.NUMERIC_CANNOT_BE_EMPTY, node.getFieldAsString()),
                )
            }
            val parsed = parseConfiguredNumber(text, pointsConfig.type)
            val lower = PointQueryNode(node.getField(), parsed, null)
            val upper = PointQueryNode(node.getField(), parsed, null)
            return PointRangeQueryNode(lower, upper, true, true, pointsConfig)
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children
}

/**
 * Converts [TermRangeQueryNode]s on configured point fields into [PointRangeQueryNode]s, matching
 * Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.processors.PointRangeQueryNodeProcessor`.
 */
public open class PointRangeQueryNodeProcessor : QueryNodeProcessorImpl() {
    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode {
        if (node is TermRangeQueryNode) {
            val config = getQueryConfigHandler() ?: return node
            val fieldName = node.getField()?.toString() ?: return node
            val fieldConfig = config.getFieldConfig(fieldName) ?: return node
            val pointsConfig = fieldConfig.get(ConfigurationKeys.POINTS_CONFIG) ?: return node
            val lower = node.getLowerBound()
            val upper = node.getUpperBound()
            val lowerText = lower?.getTextAsString() ?: ""
            val upperText = upper?.getTextAsString() ?: ""
            val lowerNum = if (lowerText.isNotEmpty()) parseConfiguredNumber(lowerText, pointsConfig.type) else null
            val upperNum = if (upperText.isNotEmpty()) parseConfiguredNumber(upperText, pointsConfig.type) else null
            val lowerPoint = PointQueryNode(node.getField(), lowerNum, null)
            val upperPoint = PointQueryNode(node.getField(), upperNum, null)
            return PointRangeQueryNode(lowerPoint, upperPoint, node.isLowerInclusive(), node.isUpperInclusive(), pointsConfig)
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children
}

internal fun parseConfiguredNumber(text: String, type: PointsType): Number = when (type) {
    PointsType.Int -> text.toIntOrNull()
        ?: throw QueryNodeParseException(MessageImpl(QueryParserMessages.COULD_NOT_PARSE_NUMBER, text))
    PointsType.Long -> text.toLongOrNull()
        ?: throw QueryNodeParseException(MessageImpl(QueryParserMessages.COULD_NOT_PARSE_NUMBER, text))
    PointsType.Float -> text.toFloatOrNull()
        ?: throw QueryNodeParseException(MessageImpl(QueryParserMessages.COULD_NOT_PARSE_NUMBER, text))
    PointsType.Double -> text.toDoubleOrNull()
        ?: throw QueryNodeParseException(MessageImpl(QueryParserMessages.COULD_NOT_PARSE_NUMBER, text))
}

/**
 * Processes string bounds of [TermRangeQueryNode]s using [ConfigurationKeys.DATE_RESOLUTION] and
 * [ConfigurationKeys.ANALYZER] normalization, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.processors.TermRangeQueryNodeProcessor`. Dates are read in
 * the `LOCALE` key's short date format, as Lucene reads them.
 */
public open class TermRangeQueryNodeProcessor : QueryNodeProcessorImpl() {
    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode {
        if (node is TermRangeQueryNode) {
            val config = getQueryConfigHandler()
            val fieldStr = node.getField()?.toString()
            val fieldConfig = fieldStr?.let { config?.getFieldConfig(it) }
            val dateRes = fieldConfig?.get(ConfigurationKeys.DATE_RESOLUTION)
            val locale = config?.get(ConfigurationKeys.LOCALE) ?: defaultLocale()
            val timeZone = config?.get(ConfigurationKeys.TIMEZONE) ?: TimeZone.currentSystemDefault()
            val lower = node.getLowerBound() ?: return node
            val upper = node.getUpperBound() ?: return node
            var part1 = lower.getTextAsString()
            var part2 = upper.getTextAsString()
            // As Lucene: both bounds convert as dates, or the first that is not a date (or no resolution) stops
            // conversion and both bounds, as they stand, are normalized by the analyzer instead.
            val converted = run {
                if (dateRes == null) return@run false
                if (part1.isNotEmpty()) {
                    val d1 = parseShortDate(part1, locale) ?: return@run false
                    part1 = DateTools.timeToString(d1.toEpochMilliseconds(), dateRes)
                    lower.setText(part1)
                }
                if (part2.isNotEmpty()) {
                    val d2 = parseShortDate(part2, locale) ?: return@run false
                    part2 = DateTools.timeToString((if (node.isUpperInclusive()) endOfDay(d2, timeZone) else d2).toEpochMilliseconds(), dateRes)
                    upper.setText(part2)
                }
                true
            }
            if (!converted && config?.get(ConfigurationKeys.ANALYZER) != null &&
                analyzerFoldsCase(config.get(ConfigurationKeys.ANALYZER)!!, fieldStr ?: "")
            ) {
                lower.setText(lowercaseLikeLucene(part1))
                upper.setText(lowercaseLikeLucene(part2))
            }
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children

}

/**
 * Rejects leading `*` or `?` wildcards unless [ConfigurationKeys.ALLOW_LEADING_WILDCARD] is `true`,
 * matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.processors.AllowLeadingWildcardProcessor`.
 */
public open class AllowLeadingWildcardProcessor : QueryNodeProcessorImpl() {
    override fun process(queryTree: QueryNode): QueryNode {
        val allowed = getQueryConfigHandler()?.get(ConfigurationKeys.ALLOW_LEADING_WILDCARD)
        if (allowed == null || !allowed) {
            return super.process(queryTree)
        }
        return queryTree
    }

    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode {
        if (node is WildcardQueryNode) {
            val text = node.getText() ?: return node
            if (text.isNotEmpty()) {
                val c = text[0]
                if ((c == '*' || c == '?') && !UnescapedCharSequence.wasEscaped(text, 0)) {
                    throw QueryNodeException(
                        MessageImpl(
                            QueryParserMessages.LEADING_WILDCARD_NOT_ALLOWED,
                            node.toQueryString(EscapeQuerySyntaxImpl()),
                        ),
                    )
                }
            }
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children
}

/**
 * Tokenizes unquoted and quoted [FieldQueryNode]s via [ConfigurationKeys.ANALYZER], expanding them
 * into [NoTokenFoundQueryNode], [SynonymQueryNode], [TokenizedPhraseQueryNode], [MultiPhraseQueryNode],
 * or boolean clauses, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.processors.AnalyzerQueryNodeProcessor`.
 */
public open class AnalyzerQueryNodeProcessor : QueryNodeProcessorImpl() {
    private var defaultOperator: Operator = Operator.OR
    private var positionIncrementsEnabled: Boolean = false

    override fun process(queryTree: QueryNode): QueryNode {
        val config = getQueryConfigHandler()
        val analyzer = config?.get(ConfigurationKeys.ANALYZER) ?: return queryTree
        defaultOperator = config.get(ConfigurationKeys.DEFAULT_OPERATOR) ?: Operator.OR
        positionIncrementsEnabled = config.get(ConfigurationKeys.ENABLE_POSITION_INCREMENTS) ?: false
        val savedAnalyzer = activeAnalyzer
        activeAnalyzer = analyzer
        return try {
            super.process(queryTree)
        } finally {
            activeAnalyzer = savedAnalyzer
        }
    }

    private var activeAnalyzer: com.oddlyclever.kucene.Analyzer? = null

    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode {
        val analyzer = activeAnalyzer ?: return node
        if (node is FieldQueryNode && node !is WildcardQueryNode && node !is FuzzyQueryNode && node.getParent() !is RangeQueryNode<*>) {
            val field = node.getFieldAsString() ?: ""
            val text = node.getTextAsString()
            val tokens = analyzer.tokenize(field, text)
            if (tokens.isEmpty()) {
                return NoTokenFoundQueryNode()
            }
            if (tokens.size == 1) {
                node.setText(tokens[0].term)
                return node
            }

            // Group tokens by position
            val groups = ArrayList<MutableList<com.oddlyclever.kucene.Token>>()
            var lastRawPos = Int.MIN_VALUE
            for (t in tokens) {
                if (groups.isEmpty() || t.position != lastRawPos) {
                    groups.add(mutableListOf(t))
                    lastRawPos = t.position
                } else {
                    groups.last().add(t)
                }
            }
            val severalAtSamePos = groups.any { it.size > 1 }
            val positionCount = groups.size

            if (severalAtSamePos) {
                if (positionCount == 1) {
                    val synChildren = groups[0].map { FieldQueryNode(field, it.term, -1, -1) }
                    return SynonymQueryNode(synChildren)
                }
                if (node is QuotedFieldQueryNode) {
                    val mpq = MultiPhraseQueryNode()
                    var prevPos = -1
                    for (group in groups) {
                        val delta = if (prevPos == -1) {
                            group[0].position.coerceAtLeast(0)
                        } else {
                            (group[0].position - prevPos).coerceAtLeast(1)
                        }
                        prevPos = group[0].position
                        group.forEachIndexed { idx, tok ->
                            val child = FieldQueryNode(field, tok.term, -1, -1)
                            val inc = if (idx == 0) {
                                if (positionIncrementsEnabled) delta else 1
                            } else {
                                0
                            }
                            child.setPositionIncrement(inc)
                            mpq.add(child)
                        }
                    }
                    return mpq
                }
                val children = groups.map { group ->
                    if (group.size == 1) {
                        FieldQueryNode(field, group[0].term, -1, -1)
                    } else {
                        SynonymQueryNode(group.map { FieldQueryNode(field, it.term, -1, -1) })
                    }
                }
                return GroupQueryNode(
                    if (defaultOperator == Operator.AND) AndQueryNode(children) else BooleanQueryNode(children),
                )
            }

            // No stacked synonyms: single token per distinct position
            if (node is QuotedFieldQueryNode) {
                val pq = TokenizedPhraseQueryNode()
                var prevPos = -1
                for (t in tokens) {
                    val fqn = FieldQueryNode(field, t.term, -1, -1)
                    val inc = if (!positionIncrementsEnabled) {
                        1
                    } else if (prevPos == -1) {
                        t.position.coerceAtLeast(0)
                    } else {
                        (t.position - prevPos).coerceAtLeast(1)
                    }
                    prevPos = t.position
                    fqn.setPositionIncrement(inc)
                    pq.add(fqn)
                }
                return pq
            }

            val children = tokens.map { FieldQueryNode(field, it.term, -1, -1) }
            val q = if (defaultOperator == Operator.AND) AndQueryNode(children) else BooleanQueryNode(children)
            return GroupQueryNode(q)
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children
}

/**
 * Strips [SlopQueryNode] wrappers whose child is neither [TokenizedPhraseQueryNode] nor
 * [MultiPhraseQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.processors.PhraseSlopQueryNodeProcessor`.
 */
public open class PhraseSlopQueryNodeProcessor : QueryNodeProcessorImpl() {
    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode {
        if (node is SlopQueryNode) {
            val child = node.getChild()
            if (child != null && child !is TokenizedPhraseQueryNode && child !is MultiPhraseQueryNode) {
                return child
            }
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children
}

/**
 * Flattens nested boolean nodes (ignoring operator precedence) and applies default
 * [ConfigurationKeys.DEFAULT_OPERATOR] / explicit `AND` modifiers, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.processors.BooleanQuery2ModifierNodeProcessor`.
 */
public open class BooleanQuery2ModifierNodeProcessor : QueryNodeProcessor {
    private var queryConfig: QueryConfigHandler? = null
    private val childrenBuffer: ArrayList<QueryNode> = ArrayList()
    private var usingAnd: Boolean = false

    override fun getQueryConfigHandler(): QueryConfigHandler? = queryConfig

    override fun setQueryConfigHandler(queryConfigHandler: QueryConfigHandler?) {
        queryConfig = queryConfigHandler
    }

    override fun process(queryTree: QueryNode): QueryNode {
        val op = getQueryConfigHandler()?.get(ConfigurationKeys.DEFAULT_OPERATOR)
            ?: throw IllegalArgumentException(
                "StandardQueryConfigHandler.ConfigurationKeys.DEFAULT_OPERATOR should be set on the QueryConfigHandler",
            )
        usingAnd = op == Operator.AND
        return processIteration(queryTree)
    }

    private fun processIteration(queryTree: QueryNode): QueryNode {
        var node = preProcessNode(queryTree)
        processChildren(node)
        node = postProcessNode(node)
        return node
    }

    protected open fun processChildren(queryTree: QueryNode) {
        val children = queryTree.getChildren() ?: return
        for (child in children) {
            processIteration(child)
        }
    }

    protected open fun preProcessNode(node: QueryNode): QueryNode {
        val parent = node.getParent()
        if (node is BooleanQueryNode) {
            if (parent is BooleanQueryNode) {
                node.setTag(TAG_REMOVE, true)
            } else {
                node.setTag(TAG_BOOLEAN_ROOT, true)
            }
        } else if (parent is BooleanQueryNode) {
            if (parent is AndQueryNode || (usingAnd && isDefaultBooleanQueryNode(parent))) {
                tagModifierButDoNotOverride(node, Modifier.MOD_REQ)
            }
        }
        return node
    }

    protected open fun postProcessNode(node: QueryNode): QueryNode {
        if (node.containsTag(TAG_BOOLEAN_ROOT)) {
            childrenBuffer.clear()
            fillChildrenBufferAndApplyModifier(node)
            node.set(childrenBuffer)
        }
        return node
    }

    protected open fun isDefaultBooleanQueryNode(toTest: QueryNode?): Boolean =
        toTest != null && toTest::class == BooleanQueryNode::class

    private fun fillChildrenBufferAndApplyModifier(parent: QueryNode) {
        for (child in parent.getChildren().orEmpty()) {
            if (child.containsTag(TAG_REMOVE)) {
                fillChildrenBufferAndApplyModifier(child)
            } else if (child.containsTag(TAG_MODIFIER)) {
                val mod = child.getTag(TAG_MODIFIER) as Modifier
                childrenBuffer.add(applyModifier(child, mod))
            } else {
                childrenBuffer.add(child)
            }
        }
    }

    private fun applyModifier(node: QueryNode, mod: Modifier): QueryNode {
        if (node !is ModifierQueryNode) {
            return BooleanModifierNode(node, mod)
        }
        if (node.getModifier() == Modifier.MOD_NONE) {
            return ModifierQueryNode(node.getChild()!!, mod)
        }
        return node
    }

    protected fun tagModifierButDoNotOverride(node: QueryNode, mod: Modifier) {
        if (node is ModifierQueryNode) {
            if (node.getModifier() == Modifier.MOD_NONE) {
                node.setTag(TAG_MODIFIER, mod)
            }
        } else {
            node.setTag(TAG_MODIFIER, mod)
        }
    }

    private companion object {
        private const val TAG_REMOVE: String = "remove"
        private const val TAG_MODIFIER: String = "wrapWithModifier"
        private const val TAG_BOOLEAN_ROOT: String = "booleanRoot"
    }
}

/**
 * Eliminates empty non-leaf AST nodes (returning [MatchNoDocsQueryNode] when the root has no
 * remaining children), matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.processors.RemoveEmptyNonLeafQueryNodeProcessor`.
 */
public open class RemoveEmptyNonLeafQueryNodeProcessor : QueryNodeProcessorImpl() {
    override fun process(queryTree: QueryNode): QueryNode {
        val processed = super.process(queryTree)
        if (!processed.isLeaf()) {
            val children = processed.getChildren()
            if (children.isNullOrEmpty()) {
                return MatchNoDocsQueryNode()
            }
        }
        return processed
    }

    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode = node

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> {
        val kept = ArrayList<QueryNode>(children.size)
        for (child in children) {
            if (!child.isLeaf()) {
                val grand = child.getChildren()
                if (!grand.isNullOrEmpty()) {
                    kept.add(child)
                }
            } else {
                kept.add(child)
            }
        }
        return kept
    }
}

/**
 * Collapses single-child [BooleanQueryNode] wrappers unless their child carries a user-specified
 * required or prohibited [ModifierQueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.processors.BooleanSingleChildOptimizationQueryNodeProcessor`.
 */
public open class BooleanSingleChildOptimizationQueryNodeProcessor : QueryNodeProcessorImpl() {
    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode {
        if (node is BooleanQueryNode) {
            val children = node.getChildren()
            if (children != null && children.size == 1) {
                val child = children[0]
                if (child is ModifierQueryNode) {
                    if (child is BooleanModifierNode || child.getModifier() == Modifier.MOD_NONE) {
                        return child
                    }
                } else {
                    return child
                }
            }
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children
}

/**
 * Applies [ConfigurationKeys.PHRASE_SLOP] to phrase nodes lacking an explicit [SlopQueryNode],
 * matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.processors.DefaultPhraseSlopQueryNodeProcessor`.
 */
public open class DefaultPhraseSlopQueryNodeProcessor : QueryNodeProcessorImpl() {
    private var processChildrenFlag: Boolean = true
    private var defaultPhraseSlop: Int = 0

    override fun process(queryTree: QueryNode): QueryNode {
        val slop = getQueryConfigHandler()?.get(ConfigurationKeys.PHRASE_SLOP)
        if (slop != null) {
            defaultPhraseSlop = slop
            return super.process(queryTree)
        }
        return queryTree
    }

    override fun preProcessNode(node: QueryNode): QueryNode {
        if (node is SlopQueryNode) {
            processChildrenFlag = false
        }
        return node
    }

    override fun processChildren(queryTree: QueryNode) {
        if (processChildrenFlag) {
            super.processChildren(queryTree)
        } else {
            processChildrenFlag = true
        }
    }

    override fun postProcessNode(node: QueryNode): QueryNode {
        if ((node is TokenizedPhraseQueryNode || node is MultiPhraseQueryNode) && defaultPhraseSlop > 0) {
            return SlopQueryNode(node, defaultPhraseSlop)
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children
}

/**
 * Wraps [FieldableNode]s carrying per-field [ConfigurationKeys.BOOST] in a [BoostQueryNode],
 * matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.processors.BoostQueryNodeProcessor`.
 */
public open class BoostQueryNodeProcessor : QueryNodeProcessorImpl() {
    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode {
        if (node is FieldableNode && (node.getParent() == null || node.getParent() !is FieldableNode)) {
            val config = getQueryConfigHandler() ?: return node
            val fieldName = node.getField()?.toString() ?: return node
            val fieldConfig = config.getFieldConfig(fieldName) ?: return node
            val boost = fieldConfig.get(ConfigurationKeys.BOOST)
            if (boost != null) {
                return BoostQueryNode(node, boost)
            }
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children
}

/**
 * Attaches [ConfigurationKeys.MULTI_TERM_REWRITE_METHOD] under [TAG_ID] onto multi-term AST nodes,
 * matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.processors.MultiTermRewriteMethodProcessor`.
 */
public open class MultiTermRewriteMethodProcessor : QueryNodeProcessorImpl() {
    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode {
        if (node is WildcardQueryNode || node is AbstractRangeQueryNode<*> || node is RegexpQueryNode) {
            val rewriteMethod = getQueryConfigHandler()?.get(ConfigurationKeys.MULTI_TERM_REWRITE_METHOD)
            if (rewriteMethod != null) {
                node.setTag(TAG_ID, rewriteMethod)
            }
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children

    public companion object {
        /** Tag key carrying the multi-term rewrite method (`"MultiTermRewriteMethodConfiguration"`). */
        public const val TAG_ID: String = "MultiTermRewriteMethodConfiguration"
    }
}

/**
 * Propagates [ConfigurationKeys.ANALYZER] onto [IntervalQueryNode]s, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.processors.IntervalQueryNodeProcessor`.
 */
public open class IntervalQueryNodeProcessor : QueryNodeProcessorImpl() {
    override fun process(queryTree: QueryNode): QueryNode {
        val analyzer = getQueryConfigHandler()?.get(ConfigurationKeys.ANALYZER)
        if (analyzer == null) return queryTree
        return super.process(queryTree)
    }

    override fun preProcessNode(node: QueryNode): QueryNode = node

    override fun postProcessNode(node: QueryNode): QueryNode {
        if (node is IntervalQueryNode) {
            val analyzer = getQueryConfigHandler()?.get(ConfigurationKeys.ANALYZER)
            node.setAnalyzer(analyzer)
        }
        return node
    }

    override fun setChildrenOrder(children: List<QueryNode>): List<QueryNode> = children
}

/**
 * Standard processor pipeline executing all standard query node transformations in Apache Lucene's
 * canonical order, matching
 * `org.apache.lucene.queryparser.flexible.standard.processors.StandardQueryNodeProcessorPipeline`.
 */
public open class StandardQueryNodeProcessorPipeline(
    queryConfig: QueryConfigHandler? = null,
) : QueryNodeProcessorPipeline(queryConfig) {
    init {
        add(WildcardQueryNodeProcessor())
        add(MultiFieldQueryNodeProcessor())
        add(FuzzyQueryNodeProcessor())
        add(RegexpQueryNodeProcessor())
        add(MatchAllDocsQueryNodeProcessor())
        add(OpenRangeQueryNodeProcessor())
        add(PointQueryNodeProcessor())
        add(PointRangeQueryNodeProcessor())
        add(TermRangeQueryNodeProcessor())
        add(AllowLeadingWildcardProcessor())
        add(AnalyzerQueryNodeProcessor())
        add(PhraseSlopQueryNodeProcessor())
        add(BooleanQuery2ModifierNodeProcessor())
        add(NoChildOptimizationQueryNodeProcessor())
        add(RemoveDeletedQueryNodesProcessor())
        add(RemoveEmptyNonLeafQueryNodeProcessor())
        add(BooleanSingleChildOptimizationQueryNodeProcessor())
        add(DefaultPhraseSlopQueryNodeProcessor())
        add(BoostQueryNodeProcessor())
        add(MultiTermRewriteMethodProcessor())
        add(IntervalQueryNodeProcessor())
    }
}
