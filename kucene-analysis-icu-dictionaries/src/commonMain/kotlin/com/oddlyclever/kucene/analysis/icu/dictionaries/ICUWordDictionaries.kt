package com.oddlyclever.kucene.analysis.icu.dictionaries

import com.oddlyclever.kucene.analysis.icu.dictionary.ICUDictionaries
import com.oddlyclever.kucene.analysis.icu.dictionary.ICUDictionarySource
import com.oddlyclever.kucene.analysis.icu.dictionaries.internal.BurmeseDictionaryData
import com.oddlyclever.kucene.analysis.icu.dictionaries.internal.CjDictionaryData
import com.oddlyclever.kucene.analysis.icu.dictionaries.internal.KhmerDictionaryData
import com.oddlyclever.kucene.analysis.icu.dictionaries.internal.LaoDictionaryData
import com.oddlyclever.kucene.analysis.icu.dictionaries.internal.ThaiDictionaryData
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * ICU 77's word dictionaries for Thai, Lao, Khmer, Burmese and Chinese/Japanese, the data behind the dictionary
 * segmentation of Lucene 10.6's `ICUTokenizer`. Call [install] once before tokenizing text in those scripts; each
 * dictionary is decoded on first use.
 */
public object ICUWordDictionaries : ICUDictionarySource {
    /** Registers these dictionaries with [ICUDictionaries]. */
    public fun install() {
        ICUDictionaries.register(this)
    }

    @OptIn(ExperimentalEncodingApi::class)
    override fun dictionaryFile(key: String): ByteArray? {
        val encoded = when (key) {
            "Thai" -> ThaiDictionaryData.BASE64
            "Laoo" -> LaoDictionaryData.BASE64
            "Khmr" -> KhmerDictionaryData.BASE64
            "Mymr" -> BurmeseDictionaryData.BASE64
            "Hani", "Hira", "Kana" -> CjDictionaryData.BASE64
            else -> return null
        }
        return Base64.decode(encoded)
    }
}
