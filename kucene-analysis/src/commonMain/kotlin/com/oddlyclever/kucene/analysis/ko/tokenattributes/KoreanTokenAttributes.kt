package com.oddlyclever.kucene.analysis.ko.tokenattributes

import com.oddlyclever.kucene.analysis.KoreanMorpheme
import com.oddlyclever.kucene.analysis.KoreanPOS
import com.oddlyclever.kucene.analysis.KoreanToken

/**
 * Token attribute exposing Korean Sejong part-of-speech metadata for a [KoreanToken], matching
 * Apache Lucene's `org.apache.lucene.analysis.ko.tokenattributes.PartOfSpeechAttribute`.
 */
public interface PartOfSpeechAttribute {
    /** Returns the [KoreanPOS.Type], or `null` if no token is set. */
    public fun getPOSType(): KoreanPOS.Type?

    /** Returns the left [KoreanPOS.Tag], or `null` if no token is set. */
    public fun getLeftPOS(): KoreanPOS.Tag?

    /** Returns the right [KoreanPOS.Tag], or `null` if no token is set. */
    public fun getRightPOS(): KoreanPOS.Tag?

    /** Returns decomposed child [KoreanMorpheme] entries, or `null` when atomic. */
    public fun getMorphemes(): Array<KoreanMorpheme>?

    /** Binds this attribute to [token] (or clears when `null`). */
    public fun setToken(token: KoreanToken?)

    /** Clears the bound token. */
    public fun clear()
}

/**
 * Default implementation of [PartOfSpeechAttribute], matching Apache Lucene's
 * `org.apache.lucene.analysis.ko.tokenattributes.PartOfSpeechAttributeImpl`.
 */
public class PartOfSpeechAttributeImpl : PartOfSpeechAttribute {
    private var token: KoreanToken? = null

    override fun getPOSType(): KoreanPOS.Type? = token?.getPOSType()

    override fun getLeftPOS(): KoreanPOS.Tag? = token?.getLeftPOS()

    override fun getRightPOS(): KoreanPOS.Tag? = token?.getRightPOS()

    override fun getMorphemes(): Array<KoreanMorpheme>? = token?.getMorphemes()

    override fun setToken(token: KoreanToken?) {
        this.token = token
    }

    override fun clear() {
        token = null
    }

    /** Copies the bound token reference to [target]. */
    public fun copyTo(target: PartOfSpeechAttribute) {
        target.setToken(token)
    }

    /** Returns a copy of this attribute referencing the same token. */
    public fun clone(): PartOfSpeechAttributeImpl =
        PartOfSpeechAttributeImpl().also { it.setToken(token) }

    override fun equals(other: Any?): Boolean =
        other is PartOfSpeechAttributeImpl && token == other.token

    override fun hashCode(): Int = token?.hashCode() ?: 0
}

/**
 * Token attribute exposing Hangul reading (for Hanja words) on a [KoreanToken], matching Apache
 * Lucene's `org.apache.lucene.analysis.ko.tokenattributes.ReadingAttribute`.
 */
public interface ReadingAttribute {
    /** Returns the Hangul reading string, or `null` if unavailable. */
    public fun getReading(): String?

    /** Binds this attribute to [token] (or clears when `null`). */
    public fun setToken(token: KoreanToken?)

    /** Clears the bound token. */
    public fun clear()
}

/**
 * Default implementation of [ReadingAttribute], matching Apache Lucene's
 * `org.apache.lucene.analysis.ko.tokenattributes.ReadingAttributeImpl`.
 */
public class ReadingAttributeImpl : ReadingAttribute {
    private var token: KoreanToken? = null

    override fun getReading(): String? = token?.getReading()

    override fun setToken(token: KoreanToken?) {
        this.token = token
    }

    override fun clear() {
        token = null
    }

    /** Copies the bound token reference to [target]. */
    public fun copyTo(target: ReadingAttribute) {
        target.setToken(token)
    }

    /** Returns a copy of this attribute referencing the same token. */
    public fun clone(): ReadingAttributeImpl =
        ReadingAttributeImpl().also { it.setToken(token) }

    override fun equals(other: Any?): Boolean =
        other is ReadingAttributeImpl && token == other.token

    override fun hashCode(): Int = token?.hashCode() ?: 0
}
