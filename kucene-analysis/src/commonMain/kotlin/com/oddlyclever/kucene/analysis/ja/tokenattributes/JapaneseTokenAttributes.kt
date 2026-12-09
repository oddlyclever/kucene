package com.oddlyclever.kucene.analysis.ja.tokenattributes

import com.oddlyclever.kucene.analysis.JapaneseToken

/**
 * Token attribute exposing the base/dictionary form of an inflected Japanese token, matching
 * Apache Lucene's `org.apache.lucene.analysis.ja.tokenattributes.BaseFormAttribute`.
 */
public interface BaseFormAttribute {
    /** Returns the base/dictionary form, or `null` if uninflected or unset. */
    public fun getBaseForm(): String?

    /** Binds this attribute to [token] (or clears when `null`). */
    public fun setToken(token: JapaneseToken?)

    /** Clears the bound token reference. */
    public fun clear()
}

/**
 * Default implementation of [BaseFormAttribute], matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.tokenattributes.BaseFormAttributeImpl`.
 */
public class BaseFormAttributeImpl : BaseFormAttribute {
    private var token: JapaneseToken? = null

    override fun getBaseForm(): String? = token?.getBaseForm()

    override fun setToken(token: JapaneseToken?) {
        this.token = token
    }

    override fun clear() {
        token = null
    }

    /** Copies the bound token reference to [target]. */
    public fun copyTo(target: BaseFormAttribute) {
        target.setToken(token)
    }

    /** Returns a copy of this attribute referencing the same token. */
    public fun clone(): BaseFormAttributeImpl =
        BaseFormAttributeImpl().also { it.setToken(token) }

    override fun equals(other: Any?): Boolean =
        other is BaseFormAttributeImpl && token == other.token

    override fun hashCode(): Int = token?.hashCode() ?: 0
}

/**
 * Token attribute exposing Japanese inflection type and form, matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.tokenattributes.InflectionAttribute`.
 */
public interface InflectionAttribute {
    /** Returns the IPADIC inflection type (cType), or `null`. */
    public fun getInflectionType(): String?

    /** Returns the IPADIC inflection form (cForm), or `null`. */
    public fun getInflectionForm(): String?

    /** Binds this attribute to [token] (or clears when `null`). */
    public fun setToken(token: JapaneseToken?)

    /** Clears the bound token reference. */
    public fun clear()
}

/**
 * Default implementation of [InflectionAttribute], matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.tokenattributes.InflectionAttributeImpl`.
 */
public class InflectionAttributeImpl : InflectionAttribute {
    private var token: JapaneseToken? = null

    override fun getInflectionType(): String? = token?.getInflectionType()

    override fun getInflectionForm(): String? = token?.getInflectionForm()

    override fun setToken(token: JapaneseToken?) {
        this.token = token
    }

    override fun clear() {
        token = null
    }

    /** Copies the bound token reference to [target]. */
    public fun copyTo(target: InflectionAttribute) {
        target.setToken(token)
    }

    /** Returns a copy of this attribute referencing the same token. */
    public fun clone(): InflectionAttributeImpl =
        InflectionAttributeImpl().also { it.setToken(token) }

    override fun equals(other: Any?): Boolean =
        other is InflectionAttributeImpl && token == other.token

    override fun hashCode(): Int = token?.hashCode() ?: 0
}

/**
 * Token attribute exposing Japanese IPADIC part-of-speech string, matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.tokenattributes.PartOfSpeechAttribute`.
 */
public interface PartOfSpeechAttribute {
    /** Returns the hierarchical part-of-speech tag, or `null` if unavailable. */
    public fun getPartOfSpeech(): String?

    /** Binds this attribute to [token] (or clears when `null`). */
    public fun setToken(token: JapaneseToken?)

    /** Clears the bound token reference. */
    public fun clear()
}

/**
 * Default implementation of [PartOfSpeechAttribute], matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.tokenattributes.PartOfSpeechAttributeImpl`.
 */
public class PartOfSpeechAttributeImpl : PartOfSpeechAttribute {
    private var token: JapaneseToken? = null

    override fun getPartOfSpeech(): String? = token?.getPartOfSpeech()

    override fun setToken(token: JapaneseToken?) {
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
 * Token attribute exposing katakana reading and pronunciation strings for a [JapaneseToken],
 * matching Apache Lucene's `org.apache.lucene.analysis.ja.tokenattributes.ReadingAttribute`.
 */
public interface ReadingAttribute {
    /** Returns the katakana reading string, or `null` if unavailable. */
    public fun getReading(): String?

    /** Returns the katakana pronunciation string, or `null` if unavailable. */
    public fun getPronunciation(): String?

    /** Binds this attribute to [token] (or clears when `null`). */
    public fun setToken(token: JapaneseToken?)

    /** Clears the bound token reference. */
    public fun clear()
}

/**
 * Default implementation of [ReadingAttribute], matching Apache Lucene's
 * `org.apache.lucene.analysis.ja.tokenattributes.ReadingAttributeImpl`.
 */
public class ReadingAttributeImpl : ReadingAttribute {
    private var token: JapaneseToken? = null

    override fun getReading(): String? = token?.getReading()

    override fun getPronunciation(): String? = token?.getPronunciation()

    override fun setToken(token: JapaneseToken?) {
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
