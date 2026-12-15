package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Armenian stop words matching Apache Lucene's `ArmenianAnalyzer.getDefaultStopSet()`.
 */
public val ArmenianStopWords: Set<String> = setOf(
    "այդ", "այլ", "այն", "այս", "դու", "դուք", "եմ", "են", "ենք", "ես", "եք", "է", "էի", "էին",
    "էինք", "էիր", "էիք", "էր", "ըստ", "թ", "ի", "ին", "իսկ", "իր", "կամ", "համար", "հետ", "հետո",
    "մենք", "մեջ", "մի", "ն", "նա", "նաև", "նրա", "նրանք", "որ", "որը", "որոնք", "որպես", "ու",
    "ում", "պիտի", "վրա", "և",
)

internal class ArmenianSnowballStemmer : SnowballProgram() {
    private var iP2 = 0
    private var iPV = 0

    private fun markRegions(): Boolean {
        iPV = limit
        iP2 = limit
        var v_1 = cursor
        lab0@ do {
            golab1@ while (true) {
                lab2@ do {
                    if (!(inGrouping(G_V, 1377, 1413))) {
                        break@lab2
                    }
                    break@golab1
                } while (false)
                if (cursor >= limit) {
                    break@lab0
                }
                cursor++
            }
            iPV = cursor
            golab3@ while (true) {
                lab4@ do {
                    if (!(outGrouping(G_V, 1377, 1413))) {
                        break@lab4
                    }
                    break@golab3
                } while (false)
                if (cursor >= limit) {
                    break@lab0
                }
                cursor++
            }
            golab5@ while (true) {
                lab6@ do {
                    if (!(inGrouping(G_V, 1377, 1413))) {
                        break@lab6
                    }
                    break@golab5
                } while (false)
                if (cursor >= limit) {
                    break@lab0
                }
                cursor++
            }
            golab7@ while (true) {
                lab8@ do {
                    if (!(outGrouping(G_V, 1377, 1413))) {
                        break@lab8
                    }
                    break@golab7
                } while (false)
                if (cursor >= limit) {
                    break@lab0
                }
                cursor++
            }
            iP2 = cursor
        } while (false)
        cursor = v_1
        return true
    }

    private fun R2(): Boolean {
        return iP2 <= cursor
    }

    private fun adjective(): Boolean {
        ket = cursor
        if (findAmongB(A_0) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        return true
    }

    private fun verb(): Boolean {
        ket = cursor
        if (findAmongB(A_1) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        return true
    }

    private fun noun(): Boolean {
        ket = cursor
        if (findAmongB(A_2) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        return true
    }

    private fun ending(): Boolean {
        ket = cursor
        if (findAmongB(A_3) == 0) {
            return false
        }
        bra = cursor
        if (!R2()) {
            return false
        }
        sliceDel()
        return true
    }

    override fun stem(): Boolean {
        markRegions()
        limitBackward = cursor
        cursor = limit
        if (cursor < iPV) {
            return false
        }
        var v_3 = limitBackward
        limitBackward = iPV
        var v_4 = limit - cursor
        ending()
        cursor = limit - v_4
        var v_5 = limit - cursor
        verb()
        cursor = limit - v_5
        var v_6 = limit - cursor
        adjective()
        cursor = limit - v_6
        var v_7 = limit - cursor
        noun()
        cursor = limit - v_7
        limitBackward = v_3
        cursor = limitBackward
        return true
    }

    private companion object {
        val A_0 = arrayOf(
            Among("\u0580\u0578\u0580\u0564", -1, 1),
            Among("\u0565\u0580\u0578\u0580\u0564", 0, 1),
            Among("\u0561\u056C\u056B", -1, 1),
            Among("\u0561\u056F\u056B", -1, 1),
            Among("\u0578\u0580\u0561\u056F", -1, 1),
            Among("\u0565\u0572", -1, 1),
            Among("\u0561\u056F\u0561\u0576", -1, 1),
            Among("\u0561\u0580\u0561\u0576", -1, 1),
            Among("\u0565\u0576", -1, 1),
            Among("\u0565\u056F\u0565\u0576", 8, 1),
            Among("\u0565\u0580\u0565\u0576", 8, 1),
            Among("\u0578\u0580\u0567\u0576", -1, 1),
            Among("\u056B\u0576", -1, 1),
            Among("\u0563\u056B\u0576", 12, 1),
            Among("\u0578\u057E\u056B\u0576", 12, 1),
            Among("\u056C\u0561\u0575\u0576", -1, 1),
            Among("\u057E\u0578\u0582\u0576", -1, 1),
            Among("\u057A\u0565\u057D", -1, 1),
            Among("\u056B\u057E", -1, 1),
            Among("\u0561\u057F", -1, 1),
            Among("\u0561\u057E\u0565\u057F", -1, 1),
            Among("\u056F\u0578\u057F", -1, 1),
            Among("\u0562\u0561\u0580", -1, 1),
        )

        val A_1 = arrayOf(
            Among("\u0561", -1, 1),
            Among("\u0561\u0581\u0561", 0, 1),
            Among("\u0565\u0581\u0561", 0, 1),
            Among("\u057E\u0565", -1, 1),
            Among("\u0561\u0581\u0580\u056B", -1, 1),
            Among("\u0561\u0581\u056B", -1, 1),
            Among("\u0565\u0581\u056B", -1, 1),
            Among("\u057E\u0565\u0581\u056B", 6, 1),
            Among("\u0561\u056C", -1, 1),
            Among("\u0568\u0561\u056C", 8, 1),
            Among("\u0561\u0576\u0561\u056C", 8, 1),
            Among("\u0565\u0576\u0561\u056C", 8, 1),
            Among("\u0561\u0581\u0576\u0561\u056C", 8, 1),
            Among("\u0565\u056C", -1, 1),
            Among("\u0568\u0565\u056C", 13, 1),
            Among("\u0576\u0565\u056C", 13, 1),
            Among("\u0581\u0576\u0565\u056C", 15, 1),
            Among("\u0565\u0581\u0576\u0565\u056C", 16, 1),
            Among("\u0579\u0565\u056C", 13, 1),
            Among("\u057E\u0565\u056C", 13, 1),
            Among("\u0561\u0581\u057E\u0565\u056C", 19, 1),
            Among("\u0565\u0581\u057E\u0565\u056C", 19, 1),
            Among("\u057F\u0565\u056C", 13, 1),
            Among("\u0561\u057F\u0565\u056C", 22, 1),
            Among("\u0578\u057F\u0565\u056C", 22, 1),
            Among("\u056F\u0578\u057F\u0565\u056C", 24, 1),
            Among("\u057E\u0561\u056E", -1, 1),
            Among("\u0578\u0582\u0574", -1, 1),
            Among("\u057E\u0578\u0582\u0574", 27, 1),
            Among("\u0561\u0576", -1, 1),
            Among("\u0581\u0561\u0576", 29, 1),
            Among("\u0561\u0581\u0561\u0576", 30, 1),
            Among("\u0561\u0581\u0580\u056B\u0576", -1, 1),
            Among("\u0561\u0581\u056B\u0576", -1, 1),
            Among("\u0565\u0581\u056B\u0576", -1, 1),
            Among("\u057E\u0565\u0581\u056B\u0576", 34, 1),
            Among("\u0561\u056C\u056B\u057D", -1, 1),
            Among("\u0565\u056C\u056B\u057D", -1, 1),
            Among("\u0561\u057E", -1, 1),
            Among("\u0561\u0581\u0561\u057E", 38, 1),
            Among("\u0565\u0581\u0561\u057E", 38, 1),
            Among("\u0561\u056C\u0578\u057E", -1, 1),
            Among("\u0565\u056C\u0578\u057E", -1, 1),
            Among("\u0561\u0580", -1, 1),
            Among("\u0561\u0581\u0561\u0580", 43, 1),
            Among("\u0565\u0581\u0561\u0580", 43, 1),
            Among("\u0561\u0581\u0580\u056B\u0580", -1, 1),
            Among("\u0561\u0581\u056B\u0580", -1, 1),
            Among("\u0565\u0581\u056B\u0580", -1, 1),
            Among("\u057E\u0565\u0581\u056B\u0580", 48, 1),
            Among("\u0561\u0581", -1, 1),
            Among("\u0565\u0581", -1, 1),
            Among("\u0561\u0581\u0580\u0565\u0581", 51, 1),
            Among("\u0561\u056C\u0578\u0582\u0581", -1, 1),
            Among("\u0565\u056C\u0578\u0582\u0581", -1, 1),
            Among("\u0561\u056C\u0578\u0582", -1, 1),
            Among("\u0565\u056C\u0578\u0582", -1, 1),
            Among("\u0561\u0584", -1, 1),
            Among("\u0581\u0561\u0584", 57, 1),
            Among("\u0561\u0581\u0561\u0584", 58, 1),
            Among("\u0561\u0581\u0580\u056B\u0584", -1, 1),
            Among("\u0561\u0581\u056B\u0584", -1, 1),
            Among("\u0565\u0581\u056B\u0584", -1, 1),
            Among("\u057E\u0565\u0581\u056B\u0584", 62, 1),
            Among("\u0561\u0576\u0584", -1, 1),
            Among("\u0581\u0561\u0576\u0584", 64, 1),
            Among("\u0561\u0581\u0561\u0576\u0584", 65, 1),
            Among("\u0561\u0581\u0580\u056B\u0576\u0584", -1, 1),
            Among("\u0561\u0581\u056B\u0576\u0584", -1, 1),
            Among("\u0565\u0581\u056B\u0576\u0584", -1, 1),
            Among("\u057E\u0565\u0581\u056B\u0576\u0584", 69, 1),
        )

        val A_2 = arrayOf(
            Among("\u0578\u0580\u0564", -1, 1),
            Among("\u0578\u0582\u0575\u0569", -1, 1),
            Among("\u0578\u0582\u0570\u056B", -1, 1),
            Among("\u0581\u056B", -1, 1),
            Among("\u056B\u056C", -1, 1),
            Among("\u0561\u056F", -1, 1),
            Among("\u0575\u0561\u056F", 5, 1),
            Among("\u0561\u0576\u0561\u056F", 5, 1),
            Among("\u056B\u056F", -1, 1),
            Among("\u0578\u0582\u056F", -1, 1),
            Among("\u0561\u0576", -1, 1),
            Among("\u057A\u0561\u0576", 10, 1),
            Among("\u057D\u057F\u0561\u0576", 10, 1),
            Among("\u0561\u0580\u0561\u0576", 10, 1),
            Among("\u0565\u0572\u0567\u0576", -1, 1),
            Among("\u0575\u0578\u0582\u0576", -1, 1),
            Among("\u0578\u0582\u0569\u0575\u0578\u0582\u0576", 15, 1),
            Among("\u0561\u056E\u0578", -1, 1),
            Among("\u056B\u0579", -1, 1),
            Among("\u0578\u0582\u057D", -1, 1),
            Among("\u0578\u0582\u057D\u057F", -1, 1),
            Among("\u0563\u0561\u0580", -1, 1),
            Among("\u057E\u0578\u0580", -1, 1),
            Among("\u0561\u057E\u0578\u0580", 22, 1),
            Among("\u0578\u0581", -1, 1),
            Among("\u0561\u0576\u0585\u0581", -1, 1),
            Among("\u0578\u0582", -1, 1),
            Among("\u0584", -1, 1),
            Among("\u0579\u0565\u0584", 27, 1),
            Among("\u056B\u0584", 27, 1),
            Among("\u0561\u056C\u056B\u0584", 29, 1),
            Among("\u0561\u0576\u056B\u0584", 29, 1),
            Among("\u057E\u0561\u056E\u0584", 27, 1),
            Among("\u0578\u0582\u0575\u0584", 27, 1),
            Among("\u0565\u0576\u0584", 27, 1),
            Among("\u0578\u0576\u0584", 27, 1),
            Among("\u0578\u0582\u0576\u0584", 27, 1),
            Among("\u0574\u0578\u0582\u0576\u0584", 36, 1),
            Among("\u056B\u0579\u0584", 27, 1),
            Among("\u0561\u0580\u0584", 27, 1),
        )

        val A_3 = arrayOf(
            Among("\u057D\u0561", -1, 1),
            Among("\u057E\u0561", -1, 1),
            Among("\u0561\u0574\u0562", -1, 1),
            Among("\u0564", -1, 1),
            Among("\u0561\u0576\u0564", 3, 1),
            Among("\u0578\u0582\u0569\u0575\u0561\u0576\u0564", 4, 1),
            Among("\u057E\u0561\u0576\u0564", 4, 1),
            Among("\u0578\u057B\u0564", 3, 1),
            Among("\u0565\u0580\u0564", 3, 1),
            Among("\u0576\u0565\u0580\u0564", 8, 1),
            Among("\u0578\u0582\u0564", 3, 1),
            Among("\u0568", -1, 1),
            Among("\u0561\u0576\u0568", 11, 1),
            Among("\u0578\u0582\u0569\u0575\u0561\u0576\u0568", 12, 1),
            Among("\u057E\u0561\u0576\u0568", 12, 1),
            Among("\u0578\u057B\u0568", 11, 1),
            Among("\u0565\u0580\u0568", 11, 1),
            Among("\u0576\u0565\u0580\u0568", 16, 1),
            Among("\u056B", -1, 1),
            Among("\u057E\u056B", 18, 1),
            Among("\u0565\u0580\u056B", 18, 1),
            Among("\u0576\u0565\u0580\u056B", 20, 1),
            Among("\u0561\u0576\u0578\u0582\u0574", -1, 1),
            Among("\u0565\u0580\u0578\u0582\u0574", -1, 1),
            Among("\u0576\u0565\u0580\u0578\u0582\u0574", 23, 1),
            Among("\u0576", -1, 1),
            Among("\u0561\u0576", 25, 1),
            Among("\u0578\u0582\u0569\u0575\u0561\u0576", 26, 1),
            Among("\u057E\u0561\u0576", 26, 1),
            Among("\u056B\u0576", 25, 1),
            Among("\u0565\u0580\u056B\u0576", 29, 1),
            Among("\u0576\u0565\u0580\u056B\u0576", 30, 1),
            Among("\u0578\u0582\u0569\u0575\u0561\u0576\u0576", 25, 1),
            Among("\u0565\u0580\u0576", 25, 1),
            Among("\u0576\u0565\u0580\u0576", 33, 1),
            Among("\u0578\u0582\u0576", 25, 1),
            Among("\u0578\u057B", -1, 1),
            Among("\u0578\u0582\u0569\u0575\u0561\u0576\u057D", -1, 1),
            Among("\u057E\u0561\u0576\u057D", -1, 1),
            Among("\u0578\u057B\u057D", -1, 1),
            Among("\u0578\u057E", -1, 1),
            Among("\u0561\u0576\u0578\u057E", 40, 1),
            Among("\u057E\u0578\u057E", 40, 1),
            Among("\u0565\u0580\u0578\u057E", 40, 1),
            Among("\u0576\u0565\u0580\u0578\u057E", 43, 1),
            Among("\u0565\u0580", -1, 1),
            Among("\u0576\u0565\u0580", 45, 1),
            Among("\u0581", -1, 1),
            Among("\u056B\u0581", 47, 1),
            Among("\u057E\u0561\u0576\u056B\u0581", 48, 1),
            Among("\u0578\u057B\u056B\u0581", 48, 1),
            Among("\u057E\u056B\u0581", 48, 1),
            Among("\u0565\u0580\u056B\u0581", 48, 1),
            Among("\u0576\u0565\u0580\u056B\u0581", 52, 1),
            Among("\u0581\u056B\u0581", 48, 1),
            Among("\u0578\u0581", 47, 1),
            Among("\u0578\u0582\u0581", 47, 1),
        )

        val G_V = charArrayOf(209.toChar(), 4.toChar(), 128.toChar(), 0.toChar(), 18.toChar())
    }
}

/**
 * Snowball stemmer filter for Armenian matching Apache Lucene's
 * `SnowballFilter(ArmenianStemmer)`.
 */
public class ArmenianStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private val stemmer = ArmenianSnowballStemmer()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemmer.stemWord(token.term))
    }
}

/**
 * Armenian [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [ArmenianStemFilter], matching Apache Lucene's `ArmenianAnalyzer`.
 */
public class ArmenianAnalyzer(
    private val stopWords: Set<String> = ArmenianStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        ArmenianStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [ArmenianAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = ArmenianStopWords
    }
}
