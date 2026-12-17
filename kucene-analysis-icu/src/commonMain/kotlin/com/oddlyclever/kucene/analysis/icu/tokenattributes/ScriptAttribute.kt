package com.oddlyclever.kucene.analysis.icu.tokenattributes

import com.oddlyclever.kucene.Attribute
import com.oddlyclever.kucene.AttributeImpl
import com.oddlyclever.kucene.AttributeReflector
import kotlin.reflect.KClass

/**
 * Token attribute storing the UTR #24 script value for a token of text, matching Apache Lucene's
 * `org.apache.lucene.analysis.icu.tokenattributes.ScriptAttribute`.
 */
public interface ScriptAttribute : Attribute {
    /** Returns the numeric script code matching [UScript] constants. */
    public fun getCode(): Int

    /** Sets the numeric script [code] matching [UScript] constants. */
    public fun setCode(code: Int)

    /** Returns the UTR #24 full script name. */
    public fun getName(): String

    /** Returns the UTR #24 abbreviated 4-letter ISO 15924 script name. */
    public fun getShortName(): String
}

/**
 * Concrete [AttributeImpl] storing the current token's [UScript] integer code, matching Apache
 * Lucene's `org.apache.lucene.analysis.icu.tokenattributes.ScriptAttributeImpl`.
 */
public open class ScriptAttributeImpl : AttributeImpl(), ScriptAttribute {
    private var code: Int = UScript.COMMON

    override fun attributeInterfaces(): List<KClass<out Attribute>> = listOf(ScriptAttribute::class)

    override fun getCode(): Int = code

    override fun setCode(code: Int) {
        this.code = code
    }

    override fun getName(): String = UScript.getName(code)

    override fun getShortName(): String = UScript.getShortName(code)

    override fun clear() {
        code = UScript.COMMON
    }

    override fun copyTo(target: AttributeImpl) {
        val t = target as? ScriptAttribute
            ?: throw IllegalArgumentException("Target attribute does not implement ScriptAttribute")
        t.setCode(code)
    }

    override fun clone(): AttributeImpl = ScriptAttributeImpl().also { it.setCode(code) }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        return other is ScriptAttributeImpl && other.code == code
    }

    override fun hashCode(): Int = code

    override fun reflectWith(reflector: AttributeReflector) {
        val name = if (code == UScript.JAPANESE) "Chinese/Japanese" else getName()
        reflector.reflect(ScriptAttribute::class, "script", name)
    }
}
