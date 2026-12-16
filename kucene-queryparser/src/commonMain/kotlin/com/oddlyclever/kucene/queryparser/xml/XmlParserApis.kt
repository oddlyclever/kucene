package com.oddlyclever.kucene.queryparser.xml

import com.oddlyclever.kucene.queryparser.XmlCoreParser
import com.oddlyclever.kucene.queryparser.XmlCorePlusExtensionsParser
import com.oddlyclever.kucene.queryparser.XmlCorePlusQueriesParser
import com.oddlyclever.kucene.queryparser.XmlElement
import com.oddlyclever.kucene.queryparser.XmlParserException
import com.oddlyclever.kucene.queryparser.XmlQueryBuilderFactory

/** Alias for [XmlParserException] matching `org.apache.lucene.queryparser.xml.ParserException`. */
public typealias ParserException = XmlParserException

/** Alias for [XmlQueryBuilderFactory] matching `org.apache.lucene.queryparser.xml.QueryBuilderFactory`. */
public typealias QueryBuilderFactory = XmlQueryBuilderFactory

/** Alias for [XmlCoreParser] matching `org.apache.lucene.queryparser.xml.CoreParser`. */
public typealias CoreParser = XmlCoreParser

/** Alias for [XmlCorePlusQueriesParser] matching `org.apache.lucene.queryparser.xml.CorePlusQueriesParser`. */
public typealias CorePlusQueriesParser = XmlCorePlusQueriesParser

/** Alias for [XmlCorePlusExtensionsParser] matching `org.apache.lucene.queryparser.xml.CorePlusExtensionsParser`. */
public typealias CorePlusExtensionsParser = XmlCorePlusExtensionsParser

/**
 * Pure-Kotlin DOM utility helpers operating on [XmlElement], matching Apache Lucene's
 * `org.apache.lucene.queryparser.xml.DOMUtils`.
 */
public object DOMUtils {
    /** Appends a new [tagName] child to [parent], holding [text] when given, like Lucene's `DOMUtils.insertChild`. */
    public fun insertChild(parent: XmlElement, tagName: String, text: String?): XmlElement =
        parent.appendChild(XmlElement(tagName, emptyMap(), emptyList(), text ?: ""))

    /** Returns the first direct child named [tagName], throwing [ParserException] if absent. */
    public fun getChildByTagOrFail(element: XmlElement, tagName: String): XmlElement =
        element.getChildByTagOrFail(tagName)

    /** Returns the first direct child element, throwing [ParserException] if none exists. */
    public fun getFirstChildOrFail(element: XmlElement): XmlElement =
        element.getFirstChildOrFail()

    /** Returns non-empty attribute [attName], throwing [ParserException] if missing or blank. */
    public fun getAttributeOrFail(element: XmlElement, attName: String): String =
        element.getAttributeOrFail(attName)

    /** Returns attribute [attName] walking ancestor elements if needed, or throws [ParserException]. */
    public fun getAttributeWithInheritanceOrFail(element: XmlElement, attName: String): String =
        element.getAttributeWithInheritanceOrFail(attName)

    /** Returns trimmed non-blank text content of [element], throwing [ParserException] if blank. */
    public fun getNonBlankTextOrFail(element: XmlElement): String =
        element.getNonBlankTextOrFail()

    /** Returns the first direct child named [tagName], or `null` if absent. */
    public fun getChildByTagName(element: XmlElement, tagName: String): XmlElement? =
        element.children.firstOrNull { it.tagName == tagName }

    /** Returns attribute [attName] from [element] or its nearest ancestor defining it, or `null`. */
    public fun getAttributeWithInheritance(element: XmlElement, attName: String): String? =
        element.getAttributeWithInheritance(attName)

    /** Returns trimmed text of the first child named [tagName], or `null` if absent. */
    public fun getChildTextByTagName(element: XmlElement, tagName: String): String? =
        getChildByTagName(element, tagName)?.textContent?.trim()?.takeIf { it.isNotEmpty() }

    /** Returns attribute [attName] or [defVal] if absent/empty. */
    public fun getAttribute(element: XmlElement, attName: String, defVal: String): String =
        element.getAttribute(attName, defVal)

    /** Returns float attribute [attName] or [defVal] if absent/empty. */
    public fun getAttribute(element: XmlElement, attName: String, defVal: Float): Float =
        element.getAttribute(attName, defVal)

    /** Returns integer attribute [attName] or [defVal] if absent/empty. */
    public fun getAttribute(element: XmlElement, attName: String, defVal: Int): Int =
        element.getAttribute(attName, defVal)

    /** Returns boolean attribute [attName] or [defVal] if absent/empty. */
    public fun getAttribute(element: XmlElement, attName: String, defVal: Boolean): Boolean =
        element.getAttribute(attName, defVal)

    /** Returns direct concatenated text content of [element]. */
    public fun getText(element: XmlElement): String = element.textContent

    /** Returns the first direct child [XmlElement] of [element], or `null` if none exists. */
    public fun getFirstChildElement(element: XmlElement): XmlElement? =
        element.children.firstOrNull()
}
