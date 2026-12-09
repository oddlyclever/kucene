package org.apache.lucene.analysis.cn.smart.hhmm

import com.oddlyclever.kucene.analysis.cn.smart.SmartBigramDictionary
import com.oddlyclever.kucene.analysis.cn.smart.SmartWordDictionary

/**
 * JVM test bridge exposing Apache Lucene 10.6.0's bundled ICTCLAS `WordDictionary` and
 * `BigramDictionary` singletons through Kucene's dictionary interfaces.
 */
object LuceneSmartCnDictBridge {
    val wordDictionary: SmartWordDictionary = object : SmartWordDictionary {
        private val delegate = WordDictionary.getInstance()
        override fun getFrequency(charArray: CharArray): Int = delegate.getFrequency(charArray)
        override fun getPrefixMatch(charArray: CharArray, knownStart: Int): Int =
            delegate.getPrefixMatch(charArray, knownStart)
        override fun isEqual(charArray: CharArray, index: Int): Boolean = delegate.isEqual(charArray, index)
    }

    val bigramDictionary: SmartBigramDictionary = object : SmartBigramDictionary {
        private val delegate = BigramDictionary.getInstance()
        override fun getFrequency(carray: CharArray): Int = delegate.getFrequency(carray)
    }
}
