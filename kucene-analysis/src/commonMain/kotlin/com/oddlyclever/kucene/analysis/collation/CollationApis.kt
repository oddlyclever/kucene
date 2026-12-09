package com.oddlyclever.kucene.analysis.collation

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.BinaryDocValuesField
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.collation.tokenattributes.CollatedTermAttributeImpl
import com.oddlyclever.kucene.analysis.foldToAscii

/**
 * Pure-Kotlin Multiplatform collation key encoder matching Apache Lucene's collation integration
 * without requiring JVM `java.text.Collator`.
 */
public fun interface CollationKeyGenerator {
    /** Encodes [text] into a lexicographically comparable binary collation key. */
    public fun getCollationKey(text: String): ByteArray

    public companion object {
        /** Case-sensitive UTF-8 codepoint collation key generator. */
        public val UTF8_CODEPOINT: CollationKeyGenerator = CollationKeyGenerator { text ->
            text.encodeToByteArray()
        }

        /** Locale-neutral lowercase UTF-8 collation key generator. */
        public val CASE_INSENSITIVE: CollationKeyGenerator = CollationKeyGenerator { text ->
            text.lowercase().encodeToByteArray()
        }

        /** ASCII-folded + lowercased UTF-8 collation key generator. */
        public val ASCII_FOLDED_CASE_INSENSITIVE: CollationKeyGenerator = CollationKeyGenerator { text ->
            foldToAscii(text).lowercase().encodeToByteArray()
        }
    }
}

/**
 * Factory creating [CollatedTermAttributeImpl] instances bound to [keyGenerator], matching Apache
 * Lucene's `org.apache.lucene.collation.CollationAttributeFactory`.
 */
public class CollationAttributeFactory(
    public val keyGenerator: CollationKeyGenerator = CollationKeyGenerator.UTF8_CODEPOINT,
) {
    /** Creates a new [CollatedTermAttributeImpl] using [keyGenerator]. */
    public fun createInstance(): CollatedTermAttributeImpl = CollatedTermAttributeImpl(keyGenerator)
}

/**
 * Binary doc-values field holder storing encoded collation keys for locale/folded sorting, matching
 * Apache Lucene's `org.apache.lucene.collation.CollationDocValuesField`.
 */
public class CollationDocValuesField(
    public val name: String,
    private val keyGenerator: CollationKeyGenerator = CollationKeyGenerator.UTF8_CODEPOINT,
) {
    private var encodedKey: ByteArray = ByteArray(0)

    /** Encodes [value] into an updated collation key. */
    public fun setStringValue(value: String) {
        encodedKey = keyGenerator.getCollationKey(value)
    }

    /** Returns a copy of the currently encoded collation key bytes. */
    public fun binaryValue(): ByteArray = encodedKey.copyOf()

    /** Returns a [BinaryDocValuesField] carrying the current collation key under [name]. */
    public fun toField(): BinaryDocValuesField = BinaryDocValuesField(name, encodedKey)
}

/**
 * Single-token keyword analyzer encoding the entire field text into a sortable hex collation key,
 * matching Apache Lucene's `org.apache.lucene.collation.CollationKeyAnalyzer`.
 */
public class CollationKeyAnalyzer(
    public val keyGenerator: CollationKeyGenerator = CollationKeyGenerator.UTF8_CODEPOINT,
) : Analyzer {
    /** Returns the raw collation key bytes for [text]. */
    public fun collationKey(text: String): ByteArray = keyGenerator.getCollationKey(text)

    override fun tokenize(fieldName: String, text: String): List<Token> {
        val hexKey = collationKey(text).joinToString("") { b ->
            (b.toInt() and 0xFF).toString(16).padStart(2, '0')
        }
        return listOf(Token(term = hexKey, position = 0, startOffset = 0, endOffset = text.length))
    }
}
