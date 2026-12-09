package com.oddlyclever.kucene.queryparser.flexible.core.util

import com.oddlyclever.kucene.queryparser.flexible.core.nodes.AndQueryNode
import com.oddlyclever.kucene.queryparser.flexible.core.nodes.QueryNode

/**
 * Null-safe object formatting helpers matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.core.util.StringUtils`.
 */
public object StringUtils {
    /** Returns `obj?.toString()`, or `null` when [obj] is `null`. */
    public fun toString(obj: Any?): String? = obj?.toString()
}

/**
 * Character sequence tracking which character positions were escaped by a backslash in the input
 * query string, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.core.util.UnescapedCharSequence`.
 */
public class UnescapedCharSequence : CharSequence {
    private val chars: CharArray
    private val wasEscapedFlags: BooleanArray

    /** Creates a sequence over [chars] paired with per-character [wasEscaped] flags. */
    public constructor(chars: CharArray, wasEscaped: BooleanArray, offset: Int, length: Int) {
        this.chars = CharArray(length)
        this.wasEscapedFlags = BooleanArray(length)
        chars.copyInto(this.chars, destinationOffset = 0, startIndex = offset, endIndex = offset + length)
        wasEscaped.copyInto(this.wasEscapedFlags, destinationOffset = 0, startIndex = offset, endIndex = offset + length)
    }

    /** Creates an unescaped sequence from plain [text]. */
    public constructor(text: CharSequence) {
        this.chars = CharArray(text.length) { text[it] }
        this.wasEscapedFlags = BooleanArray(text.length)
    }

    /** Copies an existing [UnescapedCharSequence]. */
    public constructor(copy: UnescapedCharSequence) {
        this.chars = copy.chars.copyOf()
        this.wasEscapedFlags = copy.wasEscapedFlags.copyOf()
    }

    override val length: Int
        get() = chars.size

    override fun get(index: Int): Char = chars[index]

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
        val len = endIndex - startIndex
        return UnescapedCharSequence(chars, wasEscapedFlags, startIndex, len)
    }

    /** Returns `true` if the character at [index] was preceded by a syntax escape. */
    public fun wasEscaped(index: Int): Boolean = wasEscapedFlags[index]

    /** Returns a string prefixing every escaped character with `\`. */
    public fun toStringEscaped(): String = buildString(chars.size) {
        for (i in chars.indices) {
            if (chars[i] == '\\' || wasEscapedFlags[i]) {
                append('\\')
            }
            append(chars[i])
        }
    }

    /** Returns a string prefixing escaped characters listed in [enabledChars] (and `\` itself) with `\`. */
    public fun toStringEscaped(enabledChars: CharArray): String = buildString(chars.size) {
        for (i in chars.indices) {
            if (chars[i] == '\\') {
                append('\\')
            } else {
                for (enabled in enabledChars) {
                    if (chars[i] == enabled && wasEscapedFlags[i]) {
                        append('\\')
                        break
                    }
                }
            }
            append(chars[i])
        }
    }

    override fun toString(): String = chars.concatToString()

    override fun equals(other: Any?): Boolean =
        this === other || (other is UnescapedCharSequence && chars.contentEquals(other.chars) && wasEscapedFlags.contentEquals(other.wasEscapedFlags))

    override fun hashCode(): Int = 31 * chars.contentHashCode() + wasEscapedFlags.contentHashCode()

    public companion object {
        /** Returns `true` if [text] is an [UnescapedCharSequence] escaped at [index]. */
        public fun wasEscaped(text: CharSequence, index: Int): Boolean =
            text is UnescapedCharSequence && text.wasEscapedFlags[index]

        /** Lowercases [text] while preserving [UnescapedCharSequence] escape metadata. */
        public fun toLowerCase(text: CharSequence): CharSequence {
            val lowered = text.toString().lowercase()
            return if (text is UnescapedCharSequence) {
                UnescapedCharSequence(lowered.toCharArray(), text.wasEscapedFlags, 0, lowered.length)
            } else {
                UnescapedCharSequence(lowered)
            }
        }
    }
}

/**
 * Logical tree combination utilities for [QueryNode], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.core.util.QueryNodeOperation`.
 */
public object QueryNodeOperation {
    /**
     * Combines [q1] and [q2] into a logical conjunction, flattening nested [AndQueryNode]s when
     * either input is already an [AndQueryNode].
     */
    public fun logicalAnd(q1: QueryNode?, q2: QueryNode?): QueryNode? {
        if (q1 == null) return q2
        if (q2 == null) return q1
        val op = when {
            q1 is AndQueryNode && q2 is AndQueryNode -> 0
            q1 is AndQueryNode -> 1
            q2 is AndQueryNode -> 2
            else -> 3
        }
        return try {
            when (op) {
                0 -> {
                    val result = q1.cloneTree() as AndQueryNode
                    val copy = q2.cloneTree()
                    result.add(copy.getChildren().orEmpty())
                    result
                }
                1 -> {
                    val result = q1.cloneTree() as AndQueryNode
                    result.add(q2.cloneTree())
                    result
                }
                2 -> {
                    val result = q2.cloneTree() as AndQueryNode
                    result.add(q1.cloneTree())
                    result
                }
                else -> AndQueryNode(listOf(q1.cloneTree(), q2.cloneTree()))
            }
        } catch (_: Throwable) {
            null
        }
    }
}
