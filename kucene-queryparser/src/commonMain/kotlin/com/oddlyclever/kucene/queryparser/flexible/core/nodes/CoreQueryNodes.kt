package com.oddlyclever.kucene.queryparser.flexible.core.nodes

import com.oddlyclever.kucene.queryparser.flexible.core.parser.EscapeQuerySyntax

/**
 * AST node contract for Apache Lucene's flexible query parser framework, matching
 * `org.apache.lucene.queryparser.flexible.core.nodes.QueryNode`.
 */
public interface QueryNode {
    /** Formats this subtree back into query string syntax using [escapeSyntaxParser]. */
    public fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence

    /** Returns child nodes, or `null` if this node is a leaf. */
    public fun getChildren(): List<QueryNode>?

    /** Returns `true` if this node is a leaf node. */
    public fun isLeaf(): Boolean

    /** Returns `true` if a tag matching [tagName] (case-insensitive) is attached. */
    public fun containsTag(tagName: String): Boolean

    /** Returns the value attached under [tagName] (case-insensitive), or `null`. */
    public fun getTag(tagName: String): Any?

    /** Returns the enclosing parent node, or `null` for the root. */
    public fun getParent(): QueryNode?

    /** Deep-clones this node and all descendants, clearing parent link on the cloned root. */
    public fun cloneTree(): QueryNode

    /** Appends [child] and sets its parent to this node. */
    public fun add(child: QueryNode)

    /** Appends all [children] in order. */
    public fun add(children: List<QueryNode>)

    /** Replaces all children with [children]. */
    public fun set(children: List<QueryNode>)

    /** Attaches [value] under case-insensitive [tagName]. */
    public fun setTag(tagName: String, value: Any?)

    /** Removes tag [tagName]. */
    public fun unsetTag(tagName: String)

    /** Returns a copy of attached tags. */
    public fun getTagMap(): Map<String, Any?>

    /** Detaches this node from its current parent, if any. */
    public fun removeFromParent()

    /** Detaches [childNode] from this node's child list. */
    public fun removeChildren(childNode: QueryNode)
}

/** AST node bound to a target index field, matching `FieldableNode`. */
public interface FieldableNode : QueryNode {
    /** Returns the target field name, or `null`. */
    public fun getField(): CharSequence?

    /** Sets the target field name to [fieldName]. */
    public fun setField(fieldName: CharSequence?)
}

/** AST node carrying editable text, matching `TextableQueryNode`. */
public interface TextableQueryNode {
    /** Returns the node text. */
    public fun getText(): CharSequence?

    /** Updates the node text to [text]. */
    public fun setText(text: CharSequence?)
}

/** AST node carrying a typed [T] value, matching `ValueQueryNode`. */
public interface ValueQueryNode<T> : QueryNode {
    /** Updates the node value to [value]. */
    public fun setValue(value: T)

    /** Returns the stored value. */
    public fun getValue(): T
}

/** Leaf AST node pairing a field name and typed value [T], matching `FieldValuePairQueryNode`. */
public interface FieldValuePairQueryNode<T> : FieldableNode, ValueQueryNode<T>

/** Range AST node bounded by lower/upper [FieldValuePairQueryNode] endpoints, matching `RangeQueryNode`. */
public interface RangeQueryNode<T : FieldValuePairQueryNode<*>> : FieldableNode {
    /** Returns the lower bound node, or `null` if open-ended. */
    public fun getLowerBound(): T?

    /** Returns the upper bound node, or `null` if open-ended. */
    public fun getUpperBound(): T?

    /** Returns `true` if the lower bound is inclusive. */
    public fun isLowerInclusive(): Boolean

    /** Returns `true` if the upper bound is inclusive. */
    public fun isUpperInclusive(): Boolean
}

/**
 * Mutable base implementation of [QueryNode] managing children, parent links, tags, and cloning,
 * matching Apache Lucene's `org.apache.lucene.queryparser.flexible.core.nodes.QueryNodeImpl`.
 */
public abstract class QueryNodeImpl : QueryNode {
    private var isLeafNode: Boolean = true
    private var tags: MutableMap<String, Any?> = HashMap()
    private var parent: QueryNode? = null
    private var clauses: MutableList<QueryNode>? = null

    protected var toQueryStringIgnoreFields: Boolean = false

    /** Ensures internal child list is allocated and marks this node as non-leaf. */
    protected fun allocate() {
        if (clauses == null) {
            clauses = ArrayList()
            isLeafNode = false
        }
    }

    override fun add(child: QueryNode) {
        if (isLeaf() || clauses == null) {
            throw IllegalArgumentException("Cannot add children to leaf QueryNode ${this::class.simpleName}")
        }
        clauses!!.add(child)
        (child as? QueryNodeImpl)?.setParent(this)
    }

    override fun add(children: List<QueryNode>) {
        if (isLeaf() || clauses == null) {
            throw IllegalArgumentException("Cannot add children to leaf QueryNode ${this::class.simpleName}")
        }
        for (child in children) {
            add(child)
        }
    }

    override fun isLeaf(): Boolean = isLeafNode

    override fun set(children: List<QueryNode>) {
        if (isLeaf() || clauses == null) {
            throw IllegalArgumentException("Cannot set children on leaf QueryNode ${this::class.simpleName}")
        }
        val list = clauses!!
        val existing = list.toList()
        list.clear()
        for (c in existing) {
            if (c.getParent() === this) {
                (c as? QueryNodeImpl)?.setParent(null)
            }
        }
        val copy = children.toList()
        for (c in copy) {
            c.removeFromParent()
            add(c)
        }
    }

    override fun cloneTree(): QueryNode = clone()

    /** Shallow-and-deep clone helper preserving tags and recursively cloning child nodes. */
    public open fun clone(): QueryNodeImpl {
        val cloned = shallowCopy()
        cloned.parent = null
        cloned.tags = HashMap(tags)
        cloned.clauses = null
        cloned.isLeafNode = isLeafNode
        val currentClauses = clauses
        if (currentClauses != null) {
            cloned.allocate()
            for (child in currentClauses) {
                cloned.add(child.cloneTree())
            }
        }
        return cloned
    }

    /** Creates a shallow node copy with node-specific scalar fields preserved. */
    protected open fun shallowCopy(): QueryNodeImpl =
        throw UnsupportedOperationException("${this::class.simpleName} must implement shallowCopy()")

    protected fun setParent(parent: QueryNode?) {
        this.parent = parent
    }

    override fun getParent(): QueryNode? = parent

    protected fun isRoot(): Boolean = parent == null

    override fun getChildren(): List<QueryNode>? {
        val c = clauses ?: return null
        return if (isLeaf()) null else c.toList()
    }

    override fun setTag(tagName: String, value: Any?) {
        tags[tagName.lowercase()] = value
    }

    override fun unsetTag(tagName: String) {
        tags.remove(tagName.lowercase())
    }

    override fun containsTag(tagName: String): Boolean = tagName.lowercase() in tags

    override fun getTag(tagName: String): Any? = tags[tagName.lowercase()]

    override fun getTagMap(): Map<String, Any?> = HashMap(tags)

    override fun removeChildren(childNode: QueryNode) {
        val list = clauses ?: return
        val iter = list.iterator()
        while (iter.hasNext()) {
            val item = iter.next()
            if (item === childNode) {
                iter.remove()
            }
        }
        (childNode as? QueryNodeImpl)?.setParent(null)
    }

    override fun removeFromParent() {
        val p = parent
        if (p != null) {
            parent = null
            p.removeChildren(this)
        }
    }

    protected fun isDefaultField(fld: CharSequence?): Boolean {
        if (toQueryStringIgnoreFields) return true
        return fld == null || fld.toString() == PLAINTEXT_FIELD_NAME
    }

    override fun toString(): String = "<${this::class.simpleName}>"

    public companion object {
        /** Placeholder field name when no explicit field was specified (`"_plain"`). */
        public const val PLAINTEXT_FIELD_NAME: String = "_plain"
    }
}

/** Composite boolean conjunction/disjunction node, matching `BooleanQueryNode`. */
public open class BooleanQueryNode(
    clauses: List<QueryNode>,
) : QueryNodeImpl() {
    init {
        allocate()
        set(clauses)
    }

    override fun shallowCopy(): QueryNodeImpl = BooleanQueryNode(emptyList())

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val children = getChildren().orEmpty()
        if (children.isEmpty()) return ""
        return children.joinToString(" ") { it.toQueryString(escapeSyntaxParser) }
    }
}

/** Explicit `AND` boolean AST node, matching `AndQueryNode`. */
public open class AndQueryNode(
    clauses: List<QueryNode>,
) : BooleanQueryNode(clauses) {
    override fun shallowCopy(): QueryNodeImpl = AndQueryNode(emptyList())

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val children = getChildren().orEmpty()
        if (children.isEmpty()) return ""
        val joined = children.joinToString(" AND ") { it.toQueryString(escapeSyntaxParser) }
        return if (isRoot() || children.size == 1) joined else "( $joined )"
    }
}

/** Explicit `OR` boolean AST node, matching `OrQueryNode`. */
public open class OrQueryNode(
    clauses: List<QueryNode>,
) : BooleanQueryNode(clauses) {
    override fun shallowCopy(): QueryNodeImpl = OrQueryNode(emptyList())

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val children = getChildren().orEmpty()
        if (children.isEmpty()) return ""
        val joined = children.joinToString(" OR ") { it.toQueryString(escapeSyntaxParser) }
        return if (isRoot() || children.size == 1) joined else "( $joined )"
    }
}

/** `ANY` grouped clause with minimum should-match count, matching `AnyQueryNode`. */
public open class AnyQueryNode(
    clauses: List<QueryNode>,
    private var field: CharSequence?,
    private val minimumMatchingElements: Int,
) : AndQueryNode(clauses) {
    init {
        if (clauses.isNotEmpty()) {
            for (c in clauses) {
                (c as? FieldableNode)?.setField(field)
            }
        }
    }

    /** Returns the minimum number of sub-clauses required to match. */
    public fun getMinimumMatchingElements(): Int = minimumMatchingElements

    /** Returns the shared target field name, or `null`. */
    public fun getField(): CharSequence? = field

    /** Returns [field] as a `String?`. */
    public fun getFieldAsString(): String? = field?.toString()

    /** Sets the shared target [field] name. */
    public fun setField(field: CharSequence?) {
        this.field = field
    }

    override fun shallowCopy(): QueryNodeImpl = AnyQueryNode(emptyList(), field, minimumMatchingElements)

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val minStr = if (minimumMatchingElements == 0) "" else "$minimumMatchingElements"
        val body = getChildren().orEmpty().joinToString(" ") { it.toQueryString(escapeSyntaxParser) }
        val fld = if (isDefaultField(field)) "" else "${field}:"
        return "$fld ANY $minStr ( $body )"
    }
}

/** Applies a multiplicative boost factor to a single child node, matching `BoostQueryNode`. */
public open class BoostQueryNode(
    query: QueryNode,
    private val value: Float,
) : QueryNodeImpl() {
    init {
        allocate()
        add(query)
    }

    /** Returns the wrapped child [QueryNode], or `null` if detached. */
    public fun getChild(): QueryNode? = getChildren()?.firstOrNull()

    /** Returns the float boost value. */
    public fun getValue(): Float = value

    override fun shallowCopy(): QueryNodeImpl = BoostQueryNode(DeletedQueryNode(), value)

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val child = getChild() ?: return ""
        return "(${child.toQueryString(escapeSyntaxParser)})^$value"
    }
}

/** Marker node representing a removed subtree node, matching `DeletedQueryNode`. */
public open class DeletedQueryNode : QueryNodeImpl() {
    override fun shallowCopy(): QueryNodeImpl = DeletedQueryNode()
    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence = ""
}

/** Match-none node replacing empty query subtrees, matching `MatchNoDocsQueryNode`. */
public open class MatchNoDocsQueryNode : DeletedQueryNode() {
    override fun shallowCopy(): QueryNodeImpl = MatchNoDocsQueryNode()
}

/** Marker node produced when analysis yields zero tokens, matching `NoTokenFoundQueryNode`. */
public open class NoTokenFoundQueryNode : DeletedQueryNode() {
    override fun shallowCopy(): QueryNodeImpl = NoTokenFoundQueryNode()
}

/** Leaf field-term query node, matching `FieldQueryNode`. */
public open class FieldQueryNode(
    private var field: CharSequence?,
    private var text: CharSequence?,
    private var begin: Int = -1,
    private var end: Int = -1,
) : QueryNodeImpl(), FieldValuePairQueryNode<CharSequence?>, TextableQueryNode {
    private var posIncr: Int = 0

    override fun getField(): CharSequence? = field

    override fun setField(fieldName: CharSequence?) {
        field = fieldName
    }

    override fun getText(): CharSequence? = text

    override fun setText(text: CharSequence?) {
        this.text = text
    }

    override fun getValue(): CharSequence? = text

    override fun setValue(value: CharSequence?) {
        text = value
    }

    /** Returns `getField()?.toString()`. */
    public fun getFieldAsString(): String? = field?.toString()

    /** Returns `getText()?.toString() ?: ""`. */
    public fun getTextAsString(): String = text?.toString() ?: ""

    /** Returns the source query start offset. */
    public fun getBegin(): Int = begin

    /** Updates the source query start offset. */
    public fun setBegin(begin: Int) {
        this.begin = begin
    }

    /** Returns the source query end offset. */
    public fun getEnd(): Int = end

    /** Updates the source query end offset. */
    public fun setEnd(end: Int) {
        this.end = end
    }

    /** Returns the token position increment. */
    public fun getPositionIncrement(): Int = posIncr

    /** Updates the token position increment. */
    public fun setPositionIncrement(pi: Int) {
        posIncr = pi
    }

    protected open fun getTermEscaped(escaper: EscapeQuerySyntax): CharSequence =
        escaper.escape(text ?: "", EscapeQuerySyntax.Type.NORMAL)

    override fun shallowCopy(): QueryNodeImpl = FieldQueryNode(field, text, begin, end).also {
        it.posIncr = posIncr
    }

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val term = getTermEscaped(escapeSyntaxParser)
        return if (isDefaultField(field)) term else "${field}:$term"
    }
}

/** Quoted phrase field node, matching `QuotedFieldQueryNode`. */
public open class QuotedFieldQueryNode(
    field: CharSequence?,
    text: CharSequence?,
    begin: Int = -1,
    end: Int = -1,
) : FieldQueryNode(field, text, begin, end) {
    override fun getTermEscaped(escaper: EscapeQuerySyntax): CharSequence =
        "\"${escaper.escape(getText() ?: "", EscapeQuerySyntax.Type.STRING)}\""

    override fun shallowCopy(): QueryNodeImpl = QuotedFieldQueryNode(getField(), getText(), getBegin(), getEnd())
}

/** Fuzzy term AST node carrying similarity/distance and prefix length, matching `FuzzyQueryNode`. */
public open class FuzzyQueryNode(
    field: CharSequence?,
    text: CharSequence?,
    private var minSimilarity: Float,
    begin: Int = -1,
    end: Int = -1,
) : FieldQueryNode(field, text, begin, end) {
    private var prefixLength: Int = 0

    /** Returns configured fuzzy similarity/edit distance. */
    public fun getMinSimilarity(): Float = minSimilarity

    /** Sets fuzzy similarity/edit distance. */
    public fun setMinSimilarity(minSimilarity: Float) {
        this.minSimilarity = minSimilarity
    }

    /** The fuzzy similarity/edit distance, like Lucene's `FuzzyQueryNode.getSimilarity`. */
    public fun getSimilarity(): Float = minSimilarity

    /** Sets the fuzzy similarity/edit distance, like Lucene's `FuzzyQueryNode.setSimilarity`. */
    public fun setSimilarity(similarity: Float) {
        minSimilarity = similarity
    }

    /** Returns configured common prefix length. */
    public fun getPrefixLength(): Int = prefixLength

    /** Sets common prefix length. */
    public fun setPrefixLength(prefixLength: Int) {
        this.prefixLength = prefixLength
    }

    override fun shallowCopy(): QueryNodeImpl =
        FuzzyQueryNode(getField(), getText(), minSimilarity, getBegin(), getEnd()).also {
            it.setPrefixLength(prefixLength)
        }

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence =
        "${super.toQueryString(escapeSyntaxParser)}~$minSimilarity"
}

/** Parenthesized grouping node, matching `GroupQueryNode`. */
public open class GroupQueryNode(
    query: QueryNode,
) : QueryNodeImpl() {
    init {
        allocate()
        add(query)
    }

    /** Returns the grouped child node, or `null`. */
    public fun getChild(): QueryNode? = getChildren()?.firstOrNull()

    /** Replaces the grouped child node with [child]. */
    public fun setChild(child: QueryNode) {
        set(listOf(child))
    }

    override fun shallowCopy(): QueryNodeImpl = GroupQueryNode(DeletedQueryNode())

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val c = getChild() ?: return ""
        return "( ${c.toQueryString(escapeSyntaxParser)} )"
    }
}

/** Match-all-documents AST node (`*:*`), matching `MatchAllDocsQueryNode`. */
public open class MatchAllDocsQueryNode : QueryNodeImpl() {
    override fun shallowCopy(): QueryNodeImpl = MatchAllDocsQueryNode()
    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence = "*:*"
}

/** Modifier node (`NONE`, `-`/`NOT`, `+`/`REQ`), matching `ModifierQueryNode`. */
public open class ModifierQueryNode(
    query: QueryNode,
    private val modifier: Modifier,
) : QueryNodeImpl() {
    /** Clause requirement modifier. */
    public enum class Modifier {
        /** Unmodified clause. */
        MOD_NONE,

        /** Prohibited clause (`-` / `NOT`). */
        MOD_NOT,

        /** Required clause (`+`). */
        MOD_REQ,
        ;

        /** The modifier as query syntax's short form (`""`, `-`, `+`), like Lucene's `Modifier.toDigitString`. */
        public fun toDigitString(): String = when (this) {
            MOD_NONE -> ""
            MOD_NOT -> "-"
            MOD_REQ -> "+"
        }

        /** The modifier as query syntax's long form (`""`, `NOT `, `+`), like Lucene's `Modifier.toLargeString`. */
        public fun toLargeString(): String = when (this) {
            MOD_NONE -> ""
            MOD_NOT -> "NOT "
            MOD_REQ -> "+"
        }
    }

    init {
        allocate()
        add(query)
    }

    /** Returns the wrapped child node, or `null`. */
    public fun getChild(): QueryNode? = getChildren()?.firstOrNull()

    /** Sets the wrapped child node to [child]. */
    public fun setChild(child: QueryNode) {
        set(listOf(child))
    }

    /** Returns the [Modifier] applied to [getChild]. */
    public fun getModifier(): Modifier = modifier

    override fun shallowCopy(): QueryNodeImpl = ModifierQueryNode(DeletedQueryNode(), modifier)

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val child = getChild() ?: return ""
        val prefix = when (modifier) {
            Modifier.MOD_NONE -> ""
            Modifier.MOD_NOT -> "-"
            Modifier.MOD_REQ -> "+"
        }
        return "$prefix${child.toQueryString(escapeSyntaxParser)}"
    }
}

/** Unparsed opaque schema/value AST node, matching `OpaqueQueryNode`. */
public open class OpaqueQueryNode(
    private val schema: CharSequence,
    private val value: CharSequence,
) : QueryNodeImpl() {
    /** Returns the schema identifier. */
    public fun getSchema(): CharSequence = schema

    /** Returns the opaque query value. */
    public fun getValue(): CharSequence = value

    override fun shallowCopy(): QueryNodeImpl = OpaqueQueryNode(schema, value)

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence =
        "@$schema:'$value'"
}

/** Hierarchical path node used by custom path parsers, matching `PathQueryNode`. */
public open class PathQueryNode(
    private var values: List<QueryText>,
) : QueryNodeImpl() {
    /** Replaces the path elements, like Lucene's `PathQueryNode.setPathElements`. */
    public fun setPathElements(elements: List<QueryText>) {
        values = elements
    }

    /** Single component of a [PathQueryNode]. */
    public class QueryText(
        public val value: CharSequence,
        public val begin: Int,
        public val end: Int,
    ) {
        override fun toString(): String = "$value ($begin,$end)"
    }

    /** Returns all path elements. */
    public fun getPathElements(): List<QueryText> = values

    /** Returns the path element at [index]. */
    public fun getPathElement(index: Int): QueryText = values[index]

    /** Returns the first path element, or `null` if empty. */
    public fun getFirstPathElement(): CharSequence? = values.firstOrNull()?.value

    /** Returns path elements starting from index [startIndex]. */
    public fun getPathElements(startIndex: Int): List<QueryText> = values.subList(startIndex, values.size)

    override fun shallowCopy(): QueryNodeImpl = PathQueryNode(values.toList())

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence =
        values.joinToString("/", prefix = "/") { escapeSyntaxParser.escape(it.value, EscapeQuerySyntax.Type.NORMAL) }
}

/** Applies phrase slop to a multi-token phrase child, matching `PhraseSlopQueryNode`. */
public open class PhraseSlopQueryNode(
    query: QueryNode,
    private val value: Int,
) : QueryNodeImpl(), FieldableNode {
    init {
        require(value >= 0) { "slop value must be >= 0, got $value" }
        allocate()
        add(query)
    }

    /** Returns the wrapped child node, or `null`. */
    public fun getChild(): QueryNode? = getChildren()?.firstOrNull()

    /** Returns the integer slop value. */
    public fun getValue(): Int = value

    override fun getField(): CharSequence? = (getChild() as? FieldableNode)?.getField()

    override fun setField(fieldName: CharSequence?) {
        (getChild() as? FieldableNode)?.setField(fieldName)
    }

    override fun shallowCopy(): QueryNodeImpl = PhraseSlopQueryNode(DeletedQueryNode(), value)

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val c = getChild() ?: return ""
        return "${c.toQueryString(escapeSyntaxParser)}~$value"
    }
}

/** Legacy slop node wrapper matching `SlopQueryNode`. */
public open class SlopQueryNode(
    query: QueryNode,
    private val value: Int,
) : QueryNodeImpl(), FieldableNode {
    init {
        require(value >= 0) { "slop value must be >= 0, got $value" }
        allocate()
        add(query)
    }

    /** Returns the wrapped child node, or `null`. */
    public fun getChild(): QueryNode? = getChildren()?.firstOrNull()

    /** Returns the integer slop value. */
    public fun getValue(): Int = value

    override fun getField(): CharSequence? = (getChild() as? FieldableNode)?.getField()

    override fun setField(fieldName: CharSequence?) {
        (getChild() as? FieldableNode)?.setField(fieldName)
    }

    override fun shallowCopy(): QueryNodeImpl = SlopQueryNode(DeletedQueryNode(), value)

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val c = getChild() ?: return ""
        return "${c.toQueryString(escapeSyntaxParser)}~$value"
    }
}

/** Proximity clause AST node (`SENTENCE`, `PARAGRAPH`, or numeric `NUMBER`), matching `ProximityQueryNode`. */
public open class ProximityQueryNode(
    clauses: List<QueryNode>,
    private var field: CharSequence?,
    private val proximityType: Type,
    private val distance: Int = -1,
    private val inorder: Boolean = false,
) : BooleanQueryNode(clauses) {
    /** Proximity unit granularity. */
    public enum class Type {
        /** Paragraph boundary. */
        PARAGRAPH,

        /** Sentence boundary. */
        SENTENCE,

        /** Explicit numeric distance. */
        NUMBER,
    }

    /** Encapsulates proximity [pType] and optional integer [pDistance]. */
    public class ProximityType(
        public val pType: Type,
        public val pDistance: Int = 0,
    )

    init {
        for (c in clauses) {
            (c as? FieldableNode)?.setField(field)
        }
    }

    /** Returns configured proximity unit [Type]. */
    public fun getProximityType(): Type = proximityType

    /** Returns configured distance (`-1` when not numeric). */
    public fun getDistance(): Int = distance

    /** Returns `true` if clause ordering is enforced. */
    public fun isInOrder(): Boolean = inorder

    /** Returns the shared target field, or `null`. */
    public fun getField(): CharSequence? = field

    /** Returns [field] as a `String?`. */
    public fun getFieldAsString(): String? = field?.toString()

    /** Sets the shared target [field] name. */
    public fun setField(field: CharSequence?) {
        this.field = field
    }

    override fun shallowCopy(): QueryNodeImpl =
        ProximityQueryNode(emptyList(), field, proximityType, distance, inorder)

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val body = getChildren().orEmpty().joinToString(" ") { it.toQueryString(escapeSyntaxParser) }
        val op = when (proximityType) {
            Type.PARAGRAPH -> "WITHIN PARAGRAPH"
            Type.SENTENCE -> "WITHIN SENTENCE"
            Type.NUMBER -> "WITHIN $distance"
        }
        return "$op ( $body )"
    }
}

/** Multi-token analyzed phrase AST node, matching `TokenizedPhraseQueryNode`. */
public open class TokenizedPhraseQueryNode : QueryNodeImpl(), FieldableNode {
    init {
        allocate()
    }

    override fun getField(): CharSequence? {
        val first = getChildren()?.firstOrNull()
        return (first as? FieldableNode)?.getField()
    }

    override fun setField(fieldName: CharSequence?) {
        for (c in getChildren().orEmpty()) {
            (c as? FieldableNode)?.setField(fieldName)
        }
    }

    override fun shallowCopy(): QueryNodeImpl = TokenizedPhraseQueryNode()

    override fun toQueryString(escapeSyntaxParser: EscapeQuerySyntax): CharSequence {
        val children = getChildren().orEmpty()
        if (children.isEmpty()) return ""
        return children.joinToString(",") { it.toQueryString(escapeSyntaxParser) }
    }
}
