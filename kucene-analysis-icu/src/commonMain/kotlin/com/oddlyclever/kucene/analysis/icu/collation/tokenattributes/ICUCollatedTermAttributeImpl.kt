package com.oddlyclever.kucene.analysis.icu.collation.tokenattributes

import com.oddlyclever.kucene.analysis.collation.tokenattributes.CollatedTermAttributeImpl
import com.oddlyclever.kucene.analysis.icu.collation.Collator
import com.oddlyclever.kucene.analysis.icu.collation.asCollationKeyGenerator

/**
 * A term attribute whose bytes are its text's ICU collation key, like Lucene's
 * `org.apache.lucene.analysis.icu.collation.tokenattributes.ICUCollatedTermAttributeImpl`: [getBytesRef] returns
 * [collator]'s raw sort key for the current term.
 */
public class ICUCollatedTermAttributeImpl(public val collator: Collator) {
    private val delegate = CollatedTermAttributeImpl(collator.asCollationKeyGenerator())

    /** Sets the current term text. */
    public fun setTerm(value: String): Unit = delegate.setTerm(value)

    /** The current term text. */
    public fun getTerm(): String = delegate.getTerm()

    /** Clears the term. */
    public fun clear(): Unit = delegate.clear()

    /** The collation key of the current term. */
    public fun getBytesRef(): ByteArray = delegate.getBytesRef()

    /** A copy with the same term and collator. */
    public fun clone(): ICUCollatedTermAttributeImpl = ICUCollatedTermAttributeImpl(collator).also { it.setTerm(getTerm()) }
}
