package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Nepali stop words matching Apache Lucene's `NepaliAnalyzer.getDefaultStopSet()`.
 */
public val NepaliStopWords: Set<String> = setOf(
    "छ", "र", "पनि", "छन्", "लागि", "भएको", "गरेको", "भने", "गर्न", "गर्ने", "हो", "तथा", "यो",
    "रहेको", "उनले", "थियो", "हुने", "गरेका", "थिए", "गर्दै", "तर", "नै", "को", "मा", "हुन्",
    "भन्ने", "हुन", "गरी", "त", "हुन्छ", "अब", "के", "रहेका", "गरेर", "छैन", "दिए", "भए", "यस",
    "ले", "गर्नु", "औं", "सो", "त्यो", "कि", "जुन", "यी", "का", "गरि", "ती", "न", "छु", "छौं",
    "लाई", "नि", "उप", "अक्सर", "आदि", "कसरी", "क्रमशः", "चाले", "अगाडी", "अझै", "अनुसार",
    "अन्तर्गत", "अन्य", "अन्यत्र", "अन्यथा", "अरु", "अरुलाई", "अर्को", "अर्थात", "अर्थात्", "अलग",
    "आए", "आजको", "ओठ", "आत्म", "आफू", "आफूलाई", "आफ्नै", "आफ्नो", "आयो", "उदाहरण", "उनको",
    "उहालाई", "एउटै", "एक", "एकदम", "कतै", "कम से कम", "कसै", "कसैले", "कहाँबाट", "कहिलेकाहीं",
    "का", "किन", "किनभने", "कुनै", "कुरा", "कृपया", "केही", "कोही", "गए", "गरौं", "गर्छ", "गर्छु",
    "गर्नुपर्छ", "गयौ", "गैर", "चार", "चाहनुहुन्छ", "चाहन्छु", "चाहिए", "छू", "जताततै", "जब",
    "जबकि", "जसको", "जसबाट", "जसमा", "जसलाई", "जसले", "जस्तै", "जस्तो", "जस्तोसुकै", "जहाँ", "जान",
    "जाहिर", "जे", "जो", "ठीक", "तत्काल", "तदनुसार", "तपाईको", "तपाई", "पर्याप्त", "पहिले", "पहिलो",
    "पहिल्यै", "पाँच", "पाँचौं", "तल", "तापनी", "तिनी", "तिनीहरू", "तिनीहरुको", "तिनिहरुलाई",
    "तिमी", "तिर", "तीन", "तुरुन्तै", "तेस्रो", "तेस्कारण", "पूर्व", "प्रति", "प्रतेक", "प्लस",
    "फेरी", "बने", "त्सपछि", "त्सैले", "त्यहाँ", "थिएन", "दिनुभएको", "दिनुहुन्छ", "दुई", "देखि",
    "बरु", "बारे", "बाहिर", "देखिन्छ", "देखियो", "देखे", "देखेको", "देखेर", "दोस्रो", "धेरै",
    "नजिकै", "नत्र", "नयाँ", "निम्ति", "बाहेक", "बीच", "बीचमा", "भन", "निम्न", "निम्नानुसार",
    "निर्दिष्ट", "नौ", "पक्का", "पक्कै", "पछि", "पछिल्लो", "पटक", "पर्छ", "पर्थ्यो", "भन्छन्",
    "भन्", "भन्छु", "भन्दा", "भन्नुभयो", "भर", "भित्र", "भित्री", "म", "मलाई", "मात्र", "माथि",
    "मुख्य", "मेरो", "यति", "यथोचित", "यदि", "यद्यपि", "यसको", "यसपछि", "यसबाहेक", "यसरी", "यसो",
    "यस्तो", "यहाँ", "यहाँसम्म", "या", "रही", "राखे", "राख्छ", "राम्रो", "रूप", "लगभग", "वरीपरी",
    "वास्तवमा", "बिरुद्ध", "बिशेष", "सायद", "शायद", "संग", "संगै", "सक्छ", "सट्टा", "सधै", "सबै",
    "सबैलाई", "समय", "सम्भव", "सम्म", "सही", "साँच्चै", "सात", "साथ", "साथै", "सारा", "सोही",
    "स्पष्ट", "हरे", "हरेक",
)

internal class NepaliSnowballStemmer : SnowballProgram() {
    private fun removeCategory1(): Boolean {
        var among_var = 0
        ket = cursor
        among_var = findAmongB(A_0)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> sliceDel()
            2 -> {
                lab0@ do {
                    var v_1 = limit - cursor
                    lab1@ do {
                        lab2@ do {
                            var v_2 = limit - cursor
                            lab3@ do {
                                if (!(eqSB("\u090F"))) {
                                    break@lab3
                                }
                                break@lab2
                            } while (false)
                            cursor = limit - v_2
                            if (!(eqSB("\u0947"))) {
                                break@lab1
                            }
                        } while (false)
                        break@lab0
                    } while (false)
                    cursor = limit - v_1
                    sliceDel()
                } while (false)
            }
        }
        return true
    }

    private fun checkCategory2(): Boolean {
        ket = cursor
        if (findAmongB(A_1) == 0) {
            return false
        }
        bra = cursor
        return true
    }

    private fun removeCategory2(): Boolean {
        var among_var = 0
        ket = cursor
        among_var = findAmongB(A_2)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> {
                lab0@ do {
                    var v_1 = limit - cursor
                    lab1@ do {
                        if (!(eqSB("\u092F\u094C"))) {
                            break@lab1
                        }
                        break@lab0
                    } while (false)
                    cursor = limit - v_1
                    lab2@ do {
                        if (!(eqSB("\u091B\u094C"))) {
                            break@lab2
                        }
                        break@lab0
                    } while (false)
                    cursor = limit - v_1
                    lab3@ do {
                        if (!(eqSB("\u0928\u094C"))) {
                            break@lab3
                        }
                        break@lab0
                    } while (false)
                    cursor = limit - v_1
                    if (!(eqSB("\u0925\u0947"))) {
                        return false
                    }
                } while (false)
                sliceDel()
            }
            2 -> {
                if (!(eqSB("\u0924\u094D\u0930"))) {
                    return false
                }
                sliceDel()
            }
        }
        return true
    }

    private fun removeCategory3(): Boolean {
        ket = cursor
        if (findAmongB(A_3) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        return true
    }

    override fun stem(): Boolean {
        limitBackward = cursor
        cursor = limit
        var v_1 = limit - cursor
        removeCategory1()
        cursor = limit - v_1
        var v_2 = limit - cursor
        lab0@ do {
            loop0@ while (true) {
                var v_3 = limit - cursor
                lab1@ do {
                    var v_4 = limit - cursor
                    lab2@ do {
                        var v_5 = limit - cursor
                        if (!checkCategory2()) {
                            break@lab2
                        }
                        cursor = limit - v_5
                        if (!removeCategory2()) {
                            break@lab2
                        }
                    } while (false)
                    cursor = limit - v_4
                    if (!removeCategory3()) {
                        break@lab1
                    }
                    continue@loop0
                } while (false)
                cursor = limit - v_3
                break@loop0
            }
        } while (false)
        cursor = limit - v_2
        cursor = limitBackward
        return true
    }

    private companion object {
        val A_0 = arrayOf(
            Among("\u0932\u093E\u0907", -1, 1),
            Among("\u0932\u093E\u0908", -1, 1),
            Among("\u0938\u0901\u0917", -1, 1),
            Among("\u0938\u0902\u0917", -1, 1),
            Among("\u092E\u093E\u0930\u094D\u092B\u0924", -1, 1),
            Among("\u0930\u0924", -1, 1),
            Among("\u0915\u093E", -1, 2),
            Among("\u092E\u093E", -1, 1),
            Among("\u0926\u094D\u0935\u093E\u0930\u093E", -1, 1),
            Among("\u0915\u093F", -1, 2),
            Among("\u092A\u091B\u093F", -1, 1),
            Among("\u0915\u0940", -1, 2),
            Among("\u0932\u0947", -1, 1),
            Among("\u0915\u0948", -1, 2),
            Among("\u0938\u0901\u0917\u0948", -1, 1),
            Among("\u092E\u0948", -1, 1),
            Among("\u0915\u094B", -1, 2),
        )

        val A_1 = arrayOf(
            Among("\u0901", -1, -1),
            Among("\u0902", -1, -1),
            Among("\u0948", -1, -1),
        )

        val A_2 = arrayOf(
            Among("\u0901", -1, 1),
            Among("\u0902", -1, 1),
            Among("\u0948", -1, 2),
        )

        val A_3 = arrayOf(
            Among("\u0925\u093F\u090F", -1, 1),
            Among("\u091B", -1, 1),
            Among("\u0907\u091B", 1, 1),
            Among("\u090F\u091B", 1, 1),
            Among("\u093F\u091B", 1, 1),
            Among("\u0947\u091B", 1, 1),
            Among("\u0928\u0947\u091B", 5, 1),
            Among("\u0939\u0941\u0928\u0947\u091B", 6, 1),
            Among("\u0907\u0928\u094D\u091B", 1, 1),
            Among("\u093F\u0928\u094D\u091B", 1, 1),
            Among("\u0939\u0941\u0928\u094D\u091B", 1, 1),
            Among("\u090F\u0915\u093E", -1, 1),
            Among("\u0907\u090F\u0915\u093E", 11, 1),
            Among("\u093F\u090F\u0915\u093E", 11, 1),
            Among("\u0947\u0915\u093E", -1, 1),
            Among("\u0928\u0947\u0915\u093E", 14, 1),
            Among("\u0926\u093E", -1, 1),
            Among("\u0907\u0926\u093E", 16, 1),
            Among("\u093F\u0926\u093E", 16, 1),
            Among("\u0926\u0947\u0916\u093F", -1, 1),
            Among("\u092E\u093E\u0925\u093F", -1, 1),
            Among("\u090F\u0915\u0940", -1, 1),
            Among("\u0907\u090F\u0915\u0940", 21, 1),
            Among("\u093F\u090F\u0915\u0940", 21, 1),
            Among("\u0947\u0915\u0940", -1, 1),
            Among("\u0926\u0947\u0916\u0940", -1, 1),
            Among("\u0925\u0940", -1, 1),
            Among("\u0926\u0940", -1, 1),
            Among("\u091B\u0941", -1, 1),
            Among("\u090F\u091B\u0941", 28, 1),
            Among("\u0947\u091B\u0941", 28, 1),
            Among("\u0928\u0947\u091B\u0941", 30, 1),
            Among("\u0928\u0941", -1, 1),
            Among("\u0939\u0930\u0941", -1, 1),
            Among("\u0939\u0930\u0942", -1, 1),
            Among("\u091B\u0947", -1, 1),
            Among("\u0925\u0947", -1, 1),
            Among("\u0928\u0947", -1, 1),
            Among("\u090F\u0915\u0948", -1, 1),
            Among("\u0947\u0915\u0948", -1, 1),
            Among("\u0928\u0947\u0915\u0948", 39, 1),
            Among("\u0926\u0948", -1, 1),
            Among("\u0907\u0926\u0948", 41, 1),
            Among("\u093F\u0926\u0948", 41, 1),
            Among("\u090F\u0915\u094B", -1, 1),
            Among("\u0907\u090F\u0915\u094B", 44, 1),
            Among("\u093F\u090F\u0915\u094B", 44, 1),
            Among("\u0947\u0915\u094B", -1, 1),
            Among("\u0928\u0947\u0915\u094B", 47, 1),
            Among("\u0926\u094B", -1, 1),
            Among("\u0907\u0926\u094B", 49, 1),
            Among("\u093F\u0926\u094B", 49, 1),
            Among("\u092F\u094B", -1, 1),
            Among("\u0907\u092F\u094B", 52, 1),
            Among("\u092D\u092F\u094B", 52, 1),
            Among("\u093F\u092F\u094B", 52, 1),
            Among("\u0925\u093F\u092F\u094B", 55, 1),
            Among("\u0926\u093F\u092F\u094B", 55, 1),
            Among("\u0925\u094D\u092F\u094B", 52, 1),
            Among("\u091B\u094C", -1, 1),
            Among("\u0907\u091B\u094C", 59, 1),
            Among("\u090F\u091B\u094C", 59, 1),
            Among("\u093F\u091B\u094C", 59, 1),
            Among("\u0947\u091B\u094C", 59, 1),
            Among("\u0928\u0947\u091B\u094C", 63, 1),
            Among("\u092F\u094C", -1, 1),
            Among("\u0925\u093F\u092F\u094C", 65, 1),
            Among("\u091B\u094D\u092F\u094C", 65, 1),
            Among("\u0925\u094D\u092F\u094C", 65, 1),
            Among("\u091B\u0928\u094D", -1, 1),
            Among("\u0907\u091B\u0928\u094D", 69, 1),
            Among("\u090F\u091B\u0928\u094D", 69, 1),
            Among("\u093F\u091B\u0928\u094D", 69, 1),
            Among("\u0947\u091B\u0928\u094D", 69, 1),
            Among("\u0928\u0947\u091B\u0928\u094D", 73, 1),
            Among("\u0932\u093E\u0928\u094D", -1, 1),
            Among("\u091B\u093F\u0928\u094D", -1, 1),
            Among("\u0925\u093F\u0928\u094D", -1, 1),
            Among("\u092A\u0930\u094D", -1, 1),
            Among("\u0907\u0938\u094D", -1, 1),
            Among("\u0925\u093F\u0907\u0938\u094D", 79, 1),
            Among("\u091B\u0938\u094D", -1, 1),
            Among("\u0907\u091B\u0938\u094D", 81, 1),
            Among("\u090F\u091B\u0938\u094D", 81, 1),
            Among("\u093F\u091B\u0938\u094D", 81, 1),
            Among("\u0947\u091B\u0938\u094D", 81, 1),
            Among("\u0928\u0947\u091B\u0938\u094D", 85, 1),
            Among("\u093F\u0938\u094D", -1, 1),
            Among("\u0925\u093F\u0938\u094D", 87, 1),
            Among("\u091B\u0947\u0938\u094D", -1, 1),
            Among("\u0939\u094B\u0938\u094D", -1, 1),
        )
    }
}

/**
 * Snowball stemmer filter for Nepali matching Apache Lucene's
 * `SnowballFilter(NepaliStemmer)`.
 */
public class NepaliStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private val stemmer = NepaliSnowballStemmer()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemmer.stemWord(token.term))
    }
}

/**
 * Nepali [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [DecimalDigitFilter] ->
 * [IndicNormalizationFilter] -> [StopFilter] -> [NepaliStemFilter], matching Apache Lucene's
 * `NepaliAnalyzer` (checking stem exclusions after digit folding and before Indic normalization).
 */
public class NepaliAnalyzer(
    private val stopWords: Set<String> = NepaliStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val stemmer = NepaliSnowballStemmer()

    override fun tokenize(fieldName: String, text: String): List<Token> {
        var tokens = Uax29StandardTokenizer.tokenize(fieldName, text)
        tokens = LowerCaseFilter.filter(tokens)
        tokens = DecimalDigitFilter.filter(tokens)
        val excluded = if (stemExclusions.isEmpty()) {
            null
        } else {
            BooleanArray(tokens.size) { tokens[it].term in stemExclusions }
        }
        tokens = IndicNormalizationFilter.filter(tokens)
        val out = ArrayList<Token>(tokens.size)
        for (i in tokens.indices) {
            val token = tokens[i]
            if (token.term in stopWords) continue
            val isExcluded = excluded != null && excluded[i]
            out.add(if (isExcluded) token else token.copy(term = stemmer.stemWord(token.term)))
        }
        return out
    }

    public companion object {
        /** Returns the default stopword set for [NepaliAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = NepaliStopWords
    }
}
