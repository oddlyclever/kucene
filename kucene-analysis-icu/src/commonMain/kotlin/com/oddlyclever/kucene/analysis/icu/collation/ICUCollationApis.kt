package com.oddlyclever.kucene.analysis.icu.collation

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.BinaryDocValuesField
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.collation.CollationKeyGenerator
import com.oddlyclever.kucene.analysis.icu.collation.tokenattributes.ICUCollatedTermAttributeImpl

/** [collator]'s raw sort keys as a [CollationKeyGenerator], for Kucene's collation analyzers and fields. */
public fun Collator.asCollationKeyGenerator(): CollationKeyGenerator = CollationKeyGenerator { text ->
    val key = getRawCollationKey(text)
    key.bytes.copyOf(key.size)
}

/**
 * Indexes the whole field value as one collation-key term, like Lucene's
 * `org.apache.lucene.analysis.icu.collation.ICUCollationKeyAnalyzer`. The key is ICU's raw sort key for [collator], the
 * same bytes Lucene computes; like Kucene's `CollationKeyAnalyzer`, the term carries those bytes as lowercase hex, which
 * sorts in the same order, because Kucene's analysis chain produces text terms.
 */
public class ICUCollationKeyAnalyzer(private val collator: Collator) : Analyzer {
    private val generator = collator.asCollationKeyGenerator()

    /** The raw collation key Lucene would index for [text]. */
    public fun collationKey(text: String): ByteArray = generator.getCollationKey(text)

    override fun tokenize(fieldName: String, text: String): List<Token> {
        val hexKey = collationKey(text).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        return listOf(Token(term = hexKey, position = 0, startOffset = 0, endOffset = text.length))
    }
}

/**
 * Sorted doc values of a value's collation key, like Lucene's
 * `org.apache.lucene.analysis.icu.collation.ICUCollationDocValuesField`: [binaryValue] is exactly the bytes Lucene stores.
 */
public class ICUCollationDocValuesField(public val name: String, private val collator: Collator) {
    private var key: ByteArray = ByteArray(0)

    /** Sets the field to [value]'s collation key. */
    public fun setStringValue(value: String) {
        val raw = collator.getRawCollationKey(value)
        key = raw.bytes.copyOf(raw.size)
    }

    /** The current collation key. */
    public fun binaryValue(): ByteArray = key.copyOf()

    /** A [BinaryDocValuesField] holding the current key under [name]. */
    public fun toField(): BinaryDocValuesField = BinaryDocValuesField(name, key)
}

/**
 * Creates [ICUCollatedTermAttributeImpl]s bound to [collator], like Lucene's
 * `org.apache.lucene.analysis.icu.collation.ICUCollationAttributeFactory`.
 */
public class ICUCollationAttributeFactory(private val collator: Collator) {
    /** A new term attribute computing [collator]'s keys. */
    public fun createInstance(): ICUCollatedTermAttributeImpl = ICUCollatedTermAttributeImpl(collator)
}
