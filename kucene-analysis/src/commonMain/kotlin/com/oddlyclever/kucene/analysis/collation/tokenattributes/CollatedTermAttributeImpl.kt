package com.oddlyclever.kucene.analysis.collation.tokenattributes

import com.oddlyclever.kucene.analysis.collation.CollationKeyGenerator

/**
 * Pure-Kotlin token attribute computing sortable collation key bytes from its current term,
 * matching Apache Lucene's `org.apache.lucene.collation.tokenattributes.CollatedTermAttributeImpl`.
 */
public class CollatedTermAttributeImpl(
    private val keyGenerator: CollationKeyGenerator = CollationKeyGenerator.UTF8_CODEPOINT,
) {
    private var term: String = ""

    /** Sets the current term text. */
    public fun setTerm(value: String) {
        term = value
    }

    /** Returns the current term text. */
    public fun getTerm(): String = term

    /** Clears the current term text. */
    public fun clear() {
        term = ""
    }

    /** Returns the encoded collation key bytes for the current term. */
    public fun getBytesRef(): ByteArray = keyGenerator.getCollationKey(term)

    /** Returns a copy of this attribute carrying the same term and [keyGenerator]. */
    public fun clone(): CollatedTermAttributeImpl =
        CollatedTermAttributeImpl(keyGenerator).also { it.term = term }

    override fun equals(other: Any?): Boolean =
        this === other || (other is CollatedTermAttributeImpl && term == other.term && keyGenerator == other.keyGenerator)

    override fun hashCode(): Int = term.hashCode() * 31 + keyGenerator.hashCode()
}
