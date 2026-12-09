package com.oddlyclever.kucene.queryparser.flexible.standard.nodes

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.IntervalQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.queryparser.flexible.core.QueryNodeException
import com.oddlyclever.kucene.queryparser.flexible.core.messages.QueryParserMessages
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.BooleanQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.DeletedQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.FieldQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.FieldValuePairQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.FieldableNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.GroupQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.ModifierQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.QueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.QueryNodeImpl
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.RangeQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.TextableQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.parser.EscapeQuerySyntax
import com.oddlyclever.kucene.queryparser.flexible.messages.MessageImpl
import com.oddlyclever.kucene.queryparser.flexible.standard.config.NumberDateFormat
import com.oddlyclever.kucene.queryparser.flexible.standard.config.PointsConfig
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.IntervalFunction

/**
 * Base range AST node holding lower/upper [FieldValuePairQueryNode] bounds and endpoint inclusivity,
 * matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.AbstractRangeQueryNode`.
 */
public open class AbstractRangeQueryNode<T : FieldValuePairQueryNode<*>> protected constructor() :
    QueryNodeImpl(),
    RangeQueryNode<FieldValuePairQueryNode<*>> {

    private var lowerInclusive: Boolean = false
    private var upperInclusive: Boolean = false

    init {
        allocate()
    }

    override fun getField(): CharSequence? {
        val lower = getLowerBound()
        val upper = getUpperBound()
        return lower?.getField() ?: upper?.getField()
    }

    override fun setField(fieldName: CharSequence?) {
        getLowerBound()?.setField(fieldName)
        getUpperBound()?.setField(fieldName)
    }

    @Suppress("UNCHECKED_CAST")
    override fun getLowerBound(): T? {
        val children = getChildren() ?: return null
        return children.getOrNull(0) as? T
    }

    @Suppress("UNCHECKED_CAST")
    override fun getUpperBound(): T? {
        val children = getChildren() ?: return null
        return children.getOrNull(1) as? T
    }

    override fun isLowerInclusive(): Boolean = lowerInclusive

    override fun isUpperInclusive(): Boolean = upperInclusive

    /** Updates lower/upper bound nodes and endpoint inclusivity flags. */
    public fun setBounds(lower: T?, upper: T?, lowerInclusive: Boolean, upperInclusive: Boolean) {
        if (lower != null && upper != null) {
            val lowerField = lower.getField()?.toString()
            val upperField = upper.getField()?.toString()
            if (lowerField != upperField) {
                throw IllegalArgumentException("lower and upper bounds should have the same field name")
            }
            this.lowerInclusive = lowerInclusive
            this.upperInclusive = upperInclusive
            set(listOf(lower, upper))
        } else if (lower != null) {
            this.lowerInclusive = lowerInclusive
            this.upperInclusive = upperInclusive
            set(listOf(lower))
        } else if (upper != null) {
            this.lowerInclusive = lowerInclusive
            this.upperInclusive = upperInclusive
            set(listOf(upper))
        } else {
            this.lowerInclusive = lowerInclusive
            this.upperInclusive = upperInclusive
            set(emptyList())
        }
    }

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val lower = getLowerBound()
        val upper = getUpperBound()
        val startOpen = if (lowerInclusive) "[" else "{"
        val endClose = if (upperInclusive) "]" else "}"
        val lowerStr = lower?.toQueryString(escapeSyntaxParser) ?: "*"
        val upperStr = upper?.toQueryString(escapeSyntaxParser) ?: "*"
        return "$startOpen$lowerStr TO $upperStr$endClose"
    }

    override fun toString(): String =
        "<${this::class.simpleName} lowerInclusive='$lowerInclusive' upperInclusive='$upperInclusive'>"
}

/**
 * Boolean modifier AST node marking precedence-derived modifiers, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.BooleanModifierNode`.
 */
public open class BooleanModifierNode(
    query: QueryNode,
    modifier: Modifier,
) : ModifierQueryNode(query, modifier) {
    override fun shallowCopy(): QueryNodeImpl = BooleanModifierNode(DeletedQueryNode(), getModifier())
}

/**
 * AST node representing an interval function clause (`fn:*`), matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.IntervalQueryNode`.
 */
public open class IntervalQueryNode(
    private var fieldName: String?,
    private val source: IntervalFunction,
) : QueryNodeImpl(), FieldableNode {
    private var analyzer: Analyzer? = null

    /** Converts the wrapped [IntervalFunction] into a Kucene [IntervalQuery]. */
    public fun getQuery(): Query =
        IntervalQuery(
            field = fieldName ?: "",
            source = source.toIntervalSource(fieldName ?: "", analyzer ?: StandardAnalyzer),
        )

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): String {
        val fld = if (isDefaultField(fieldName)) "" else "${fieldName}:"
        return "$fld$source"
    }

    override fun toString(): String = "<interval field='$fieldName' source='$source'/>"

    override fun getField(): CharSequence? = fieldName

    override fun setField(fieldName: CharSequence?) {
        this.fieldName = fieldName?.toString()
    }

    /** Associates [analyzer] with this interval query node for tokenizing analyzed interval terms. */
    public fun setAnalyzer(analyzer: Analyzer?) {
        this.analyzer = analyzer
    }

    override fun shallowCopy(): QueryNodeImpl = IntervalQueryNode(fieldName, source).also {
        it.analyzer = analyzer
    }

    override fun cloneTree(): IntervalQueryNode = super.cloneTree() as IntervalQueryNode
}

/**
 * AST node wrapping a [GroupQueryNode] with a `@minShouldMatch` threshold, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.MinShouldMatchNode`.
 */
public open class MinShouldMatchNode(
    /** Minimum number of optional sub-clauses required to match. */
    public val minShouldMatch: Int,
    /** Wrapped grouped query node. */
    public val groupQueryNode: GroupQueryNode,
) : QueryNodeImpl() {
    init {
        allocate()
        add(groupQueryNode)
    }

    override fun shallowCopy(): QueryNodeImpl = MinShouldMatchNode(minShouldMatch, GroupQueryNode(DeletedQueryNode()))

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence =
        "${groupQueryNode.toQueryString(escapeSyntaxParser)}@$minShouldMatch"
}

/**
 * AST node representing a multi-phrase query (multiple alternatives per phrase slot), matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode`.
 */
public open class MultiPhraseQueryNode : QueryNodeImpl(), FieldableNode {
    init {
        allocate()
    }

    override fun shallowCopy(): QueryNodeImpl = MultiPhraseQueryNode()

    override fun toString(): String {
        val children = getChildren()
        if (children.isNullOrEmpty()) return "<multiPhrase/>"
        val body = children.joinToString("\n") { it.toString() }
        return "<multiPhrase>\n$body\n</multiPhrase>"
    }

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val children = getChildren().orEmpty()
        if (children.isEmpty()) return ""
        return children.joinToString(",") { it.toQueryString(escapeSyntaxParser) }
    }

    override fun getField(): CharSequence? =
        (getChildren()?.firstOrNull() as? FieldableNode)?.getField()

    override fun setField(fieldName: CharSequence?) {
        for (c in getChildren().orEmpty()) {
            (c as? FieldableNode)?.setField(fieldName)
        }
    }
}

/**
 * Numeric point value AST node paired with a field name and optional [NumberDateFormat], matching
 * Apache Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.PointQueryNode`.
 */
public open class PointQueryNode(
    private var fieldName: CharSequence?,
    private var numericValue: Number?,
    private var numberFormat: NumberDateFormat? = null,
) : QueryNodeImpl(), FieldValuePairQueryNode<Number?> {
    override fun getField(): CharSequence? = fieldName

    override fun setField(fieldName: CharSequence?) {
        this.fieldName = fieldName
    }

    override fun getValue(): Number? = numericValue

    override fun setValue(value: Number?) {
        numericValue = value
    }

    /** Returns the [NumberDateFormat] used for formatting this value, or `null`. */
    public fun getNumberFormat(): NumberDateFormat? = numberFormat

    /** Sets the [NumberDateFormat] used when rendering query strings. */
    public fun setNumberFormat(numberFormat: NumberDateFormat?) {
        this.numberFormat = numberFormat
    }

    private fun getTermEscaped(escaper: EscapeQuerySyntax): CharSequence {
        val v = numericValue ?: return ""
        val nf = numberFormat
        val formatted = if (nf != null) nf.format(v.toLong()) else v.toString()
        return escaper.escape(formatted, EscapeQuerySyntax.Type.NORMAL)
    }

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val term = getTermEscaped(escapeSyntaxParser)
        return if (isDefaultField(fieldName)) term else "${fieldName}:$term"
    }

    override fun shallowCopy(): QueryNodeImpl = PointQueryNode(fieldName, numericValue, numberFormat)

    override fun toString(): String = "<point field='$fieldName' number='$numericValue'/>"
}

/**
 * Numeric point range AST node backed by [PointsConfig], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.PointRangeQueryNode`.
 */
public open class PointRangeQueryNode : AbstractRangeQueryNode<PointQueryNode> {
    /** Per-field points configuration governing numeric point type interpretation. */
    public var numericConfig: PointsConfig
        private set

    /** Constructs a point range over [lower]..[upper] with inclusivity flags and [numericConfig]. */
    public constructor(
        lower: PointQueryNode?,
        upper: PointQueryNode?,
        lowerInclusive: Boolean,
        upperInclusive: Boolean,
        numericConfig: PointsConfig,
    ) : super() {
        this.numericConfig = numericConfig
        setBounds(lower, upper, lowerInclusive, upperInclusive, numericConfig)
    }

    /** Updates range endpoints, inclusivity flags, and [numericConfig]. */
    public fun setBounds(
        lower: PointQueryNode?,
        upper: PointQueryNode?,
        lowerInclusive: Boolean,
        upperInclusive: Boolean,
        numericConfig: PointsConfig,
    ) {
        if (lower == null && upper == null) {
            throw QueryNodeException(MessageImpl(QueryParserMessages.POINT_RANGE_QUERY_CANNOT_BE_OPEN_ENDED))
        }
        this.numericConfig = numericConfig
        super.setBounds(lower, upper, lowerInclusive, upperInclusive)
    }

    /** Returns the [PointsConfig] associated with this range node. */
    public fun getPointsConfig(): PointsConfig = numericConfig

    override fun shallowCopy(): QueryNodeImpl =
        PointRangeQueryNode(
            PointQueryNode(null, null, null),
            PointQueryNode(null, null, null),
            isLowerInclusive(),
            isUpperInclusive(),
            numericConfig,
        )

    override fun toString(): String =
        "<pointRange lowerInclusive='${isLowerInclusive()}' upperInclusive='${isUpperInclusive()}' type='${numericConfig.type}'>"
}

/**
 * Wildcard query AST node (`*` and `?`), matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.WildcardQueryNode`.
 */
public open class WildcardQueryNode : FieldQueryNode {
    /** Constructs a wildcard node targeting [field] with pattern [text] spanning `[begin, end)`. */
    public constructor(
        field: CharSequence?,
        text: CharSequence?,
        begin: Int = -1,
        end: Int = -1,
    ) : super(field, text, begin, end)

    /** Copies field, text, and offsets from an existing [FieldQueryNode]. */
    public constructor(fqn: FieldQueryNode) : super(fqn.getField(), fqn.getText(), fqn.getBegin(), fqn.getEnd())

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val t = getText() ?: ""
        return if (isDefaultField(getField())) t else "${getField()}:$t"
    }

    override fun shallowCopy(): QueryNodeImpl = WildcardQueryNode(getField(), getText(), getBegin(), getEnd())

    override fun cloneTree(): WildcardQueryNode = super.cloneTree() as WildcardQueryNode

    override fun toString(): String = "<wildcard field='${getField()}' term='${getText()}'/>"
}

/**
 * Prefix wildcard AST node (`foo*`), matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.PrefixWildcardQueryNode`.
 */
public open class PrefixWildcardQueryNode : WildcardQueryNode {
    /** Constructs a prefix wildcard node targeting [field] with pattern [text] spanning `[begin, end)`. */
    public constructor(
        field: CharSequence?,
        text: CharSequence?,
        begin: Int = -1,
        end: Int = -1,
    ) : super(field, text, begin, end)

    /** Copies field, text, and offsets from an existing [FieldQueryNode]. */
    public constructor(fqn: FieldQueryNode) : super(fqn)

    override fun shallowCopy(): QueryNodeImpl = PrefixWildcardQueryNode(getField(), getText(), getBegin(), getEnd())

    override fun cloneTree(): PrefixWildcardQueryNode = super.cloneTree() as PrefixWildcardQueryNode

    override fun toString(): String = "<prefixWildcard field='${getField()}' term='${getText()}'/>"
}

/**
 * Regular expression AST node (`/pattern/`), matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.RegexpQueryNode`.
 */
public open class RegexpQueryNode : QueryNodeImpl, TextableQueryNode, FieldableNode {
    private var fieldName: CharSequence?
    private var textValue: CharSequence?

    /** Constructs a regexp node slicing `[begin, end)` out of [text] for [field]. */
    public constructor(field: CharSequence?, text: CharSequence?, begin: Int, end: Int) {
        this.fieldName = field
        this.textValue = if (text != null && begin >= 0 && end >= begin && end <= text.length) {
            text.subSequence(begin, end)
        } else {
            text
        }
    }

    /** Constructs a regexp node from full pattern [text] for [field]. */
    public constructor(field: CharSequence?, text: CharSequence?) {
        this.fieldName = field
        this.textValue = text
    }

    /** Encodes the regexp pattern as UTF-8 bytes (`BytesRef` equivalent in pure KMP). */
    public fun textToBytesRef(): ByteArray = (textValue?.toString() ?: "").encodeToByteArray()

    override fun getText(): CharSequence? = textValue

    override fun setText(text: CharSequence?) {
        textValue = text
    }

    override fun getField(): CharSequence? = fieldName

    /** Returns [getField] as a nullable `String`. */
    public fun getFieldAsString(): String? = fieldName?.toString()

    override fun setField(fieldName: CharSequence?) {
        this.fieldName = fieldName
    }

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val body = "/$textValue/"
        return if (isDefaultField(fieldName)) body else "${fieldName}:$body"
    }

    override fun shallowCopy(): QueryNodeImpl = RegexpQueryNode(fieldName, textValue)

    override fun cloneTree(): RegexpQueryNode = super.cloneTree() as RegexpQueryNode

    override fun toString(): String = "<regexp field='$fieldName' term='$textValue'/>"
}

/**
 * Synonym boolean AST node grouping co-occurring analyzed terms, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.SynonymQueryNode`.
 */
public open class SynonymQueryNode(
    clauses: List<QueryNode>,
) : BooleanQueryNode(clauses) {
    override fun shallowCopy(): QueryNodeImpl = SynonymQueryNode(emptyList())
}

/**
 * String term range AST node (`[lower TO upper]`), matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.TermRangeQueryNode`.
 */
public open class TermRangeQueryNode(
    lower: FieldQueryNode?,
    upper: FieldQueryNode?,
    lowerInclusive: Boolean,
    upperInclusive: Boolean,
) : AbstractRangeQueryNode<FieldQueryNode>() {
    init {
        setBounds(lower, upper, lowerInclusive, upperInclusive)
    }

    override fun shallowCopy(): QueryNodeImpl =
        TermRangeQueryNode(null, null, isLowerInclusive(), isUpperInclusive())
}
