package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Tamil stop words matching Apache Lucene's `TamilAnalyzer.getDefaultStopSet()`.
 */
public val TamilStopWords: Set<String> = setOf(
    "ஒரு", "என்று", "மற்றும்", "இந்த", "இது", "என்ற", "கொண்டு", "என்பது", "பல", "ஆகும்", "அல்லது",
    "அவர்", "நான்", "உள்ள", "அந்த", "இவர்", "என", "முதல்", "என்ன", "இருந்து", "சில", "என்", "போன்ற",
    "வேண்டும்", "வந்து", "இதன்", "அது", "அவன்", "தான்", "பலரும்", "என்னும்", "மேலும்", "பின்னர்",
    "கொண்ட", "இருக்கும்", "தனது", "உள்ளது", "போது", "என்றும்", "அதன்", "தன்", "பிறகு", "அவர்கள்",
    "வரை", "அவள்", "நீ", "ஆகிய", "இருந்தது", "உள்ளன", "வந்த", "இருந்த", "மிகவும்", "இங்கு", "மீது",
    "ஓர்", "இவை", "இந்தக்", "பற்றி", "வரும்", "வேறு", "இரு", "இதில்", "போல்", "இப்போது", "அவரது",
    "மட்டும்", "இந்தப்", "எனும்", "மேல்", "பின்", "சேர்ந்த", "ஆகியோர்", "எனக்கு", "இன்னும்",
    "அந்தப்", "அன்று", "ஒரே", "மிக", "அங்கு", "பல்வேறு", "விட்டு", "பெரும்", "அதை", "பற்றிய", "உன்",
    "அதிக", "அந்தக்", "பேர்", "இதனால்", "அவை", "அதே", "ஏன்", "முறை", "யார்", "என்பதை", "எல்லாம்",
    "மட்டுமே", "இங்கே", "அங்கே", "இடம்", "இடத்தில்", "அதில்", "நாம்", "அதற்கு", "எனவே", "பிற",
    "சிறு", "மற்ற", "விட", "எந்த", "எனவும்", "எனப்படும்", "எனினும்", "அடுத்த", "இதனை", "இதை",
    "கொள்ள", "இந்தத்", "இதற்கு", "அதனால்", "தவிர", "போல", "வரையில்", "சற்று", "எனக்",
)

internal class TamilSnowballStemmer : SnowballProgram() {
    private var bFoundVetrumaiUrupu = false
    private var bFoundAMatch = false

    private fun hasMinLength(): Boolean {
        return length > 4
    }

    private fun fixVaStart(): Boolean {
        var among_var = 0
        bra = cursor
        among_var = findAmong(A_0)
        if (among_var == 0) {
            return false
        }
        ket = cursor
        when (among_var) {
            1 -> sliceFrom("\u0B93")
            2 -> sliceFrom("\u0B92")
            3 -> sliceFrom("\u0B89")
            4 -> sliceFrom("\u0B8A")
        }
        return true
    }

    private fun fixEndings(): Boolean {
        var v_1 = cursor
        lab0@ do {
            loop0@ while (true) {
                var v_2 = cursor
                lab1@ do {
                    if (!fixEnding()) {
                        break@lab1
                    }
                    continue@loop0
                } while (false)
                cursor = v_2
                break@loop0
            }
        } while (false)
        cursor = v_1
        return true
    }

    private fun removeQuestionPrefixes(): Boolean {
        bra = cursor
        if (!(eqS("\u0B8E"))) {
            return false
        }
        if (findAmong(A_1) == 0) {
            return false
        }
        if (!(eqS("\u0BCD"))) {
            return false
        }
        ket = cursor
        sliceDel()
        var v_1 = cursor
        fixVaStart()
        cursor = v_1
        return true
    }

    private fun fixEnding(): Boolean {
        var among_var = 0
        if (length <= 3) {
            return false
        }
        limitBackward = cursor
        cursor = limit
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                ket = cursor
                among_var = findAmongB(A_5)
                if (among_var == 0) {
                    break@lab1
                }
                bra = cursor
                when (among_var) {
                    1 -> sliceDel()
                    2 -> {
                        var v_2 = limit - cursor
                        if (findAmongB(A_2) == 0) {
                            break@lab1
                        }
                        cursor = limit - v_2
                        sliceDel()
                    }
                    3 -> sliceFrom("\u0BB3\u0BCD")
                    4 -> sliceFrom("\u0BB2\u0BCD")
                    5 -> sliceFrom("\u0B9F\u0BC1")
                    6 -> {
                        if (!(bFoundVetrumaiUrupu)) {
                            break@lab1
                        }
                        if (true) {
                            var v_3 = limit - cursor
                            lab2@ do {
                                if (!(eqSB("\u0BC8"))) {
                                    break@lab2
                                }
                                break@lab1
                            } while (false)
                            cursor = limit - v_3
                        }
                        sliceFrom("\u0BAE\u0BCD")
                    }
                    7 -> sliceFrom("\u0BCD")
                    8 -> {
                        if (true) {
                            var v_4 = limit - cursor
                            lab3@ do {
                                if (findAmongB(A_3) == 0) {
                                    break@lab3
                                }
                                break@lab1
                            } while (false)
                            cursor = limit - v_4
                        }
                        sliceDel()
                    }
                    9 -> {
                        among_var = findAmongB(A_4)
                        when (among_var) {
                            1 -> sliceDel()
                            2 -> sliceFrom("\u0BAE\u0BCD")
                        }
                    }
                }
                break@lab0
            } while (false)
            cursor = limit - v_1
            ket = cursor
            if (!(eqSB("\u0BCD"))) {
                return false
            }
            lab4@ do {
                var v_5 = limit - cursor
                lab5@ do {
                    if (findAmongB(A_6) == 0) {
                        break@lab5
                    }
                    var v_6 = limit - cursor
                    lab6@ do {
                        if (!(eqSB("\u0BCD"))) {
                            cursor = limit - v_6
                            break@lab6
                        }
                        if (findAmongB(A_7) == 0) {
                            cursor = limit - v_6
                            break@lab6
                        }
                    } while (false)
                    bra = cursor
                    sliceDel()
                    break@lab4
                } while (false)
                cursor = limit - v_5
                lab7@ do {
                    if (findAmongB(A_8) == 0) {
                        break@lab7
                    }
                    bra = cursor
                    if (!(eqSB("\u0BCD"))) {
                        break@lab7
                    }
                    sliceDel()
                    break@lab4
                } while (false)
                cursor = limit - v_5
                var v_7 = limit - cursor
                if (findAmongB(A_9) == 0) {
                    return false
                }
                cursor = limit - v_7
                bra = cursor
                sliceDel()
            } while (false)
        } while (false)
        cursor = limitBackward
        return true
    }

    private fun removePronounPrefixes(): Boolean {
        bra = cursor
        if (findAmong(A_10) == 0) {
            return false
        }
        if (findAmong(A_11) == 0) {
            return false
        }
        if (!(eqS("\u0BCD"))) {
            return false
        }
        ket = cursor
        sliceDel()
        var v_1 = cursor
        fixVaStart()
        cursor = v_1
        return true
    }

    private fun removePluralSuffix(): Boolean {
        var among_var = 0
        limitBackward = cursor
        cursor = limit
        ket = cursor
        among_var = findAmongB(A_13)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> {
                lab0@ do {
                    var v_1 = limit - cursor
                    lab1@ do {
                        if (findAmongB(A_12) == 0) {
                            break@lab1
                        }
                        sliceFrom("\u0BC1\u0B99\u0BCD")
                        break@lab0
                    } while (false)
                    cursor = limit - v_1
                    sliceFrom("\u0BCD")
                } while (false)
            }
            2 -> sliceFrom("\u0BB2\u0BCD")
            3 -> sliceFrom("\u0BB3\u0BCD")
            4 -> sliceDel()
        }
        cursor = limitBackward
        return true
    }

    private fun removeQuestionSuffixes(): Boolean {
        if (!hasMinLength()) {
            return false
        }
        limitBackward = cursor
        cursor = limit
        var v_1 = limit - cursor
        lab0@ do {
            ket = cursor
            if (findAmongB(A_14) == 0) {
                break@lab0
            }
            bra = cursor
            sliceFrom("\u0BCD")
        } while (false)
        cursor = limit - v_1
        cursor = limitBackward
        fixEndings()
        return true
    }

    private fun removeCommandSuffixes(): Boolean {
        if (!hasMinLength()) {
            return false
        }
        limitBackward = cursor
        cursor = limit
        ket = cursor
        if (findAmongB(A_15) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        cursor = limitBackward
        return true
    }

    private fun removeUm(): Boolean {
        if (!hasMinLength()) {
            return false
        }
        limitBackward = cursor
        cursor = limit
        ket = cursor
        if (!(eqSB("\u0BC1\u0BAE\u0BCD"))) {
            return false
        }
        bra = cursor
        sliceFrom("\u0BCD")
        cursor = limitBackward
        var v_1 = cursor
        fixEnding()
        cursor = v_1
        return true
    }

    private fun removeCommonWordEndings(): Boolean {
        var among_var = 0
        if (!hasMinLength()) {
            return false
        }
        limitBackward = cursor
        cursor = limit
        ket = cursor
        among_var = findAmongB(A_17)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> sliceFrom("\u0BCD")
            2 -> {
                if (true) {
                    var v_1 = limit - cursor
                    lab0@ do {
                        if (findAmongB(A_16) == 0) {
                            break@lab0
                        }
                        return false
                    } while (false)
                    cursor = limit - v_1
                }
                sliceFrom("\u0BCD")
            }
            3 -> sliceDel()
        }
        cursor = limitBackward
        fixEndings()
        return true
    }

    private fun removeVetrumaiUrupukal(): Boolean {
        var among_var = 0
        bFoundVetrumaiUrupu = false
        if (!hasMinLength()) {
            return false
        }
        limitBackward = cursor
        cursor = limit
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                var v_2 = limit - cursor
                ket = cursor
                among_var = findAmongB(A_20)
                if (among_var == 0) {
                    break@lab1
                }
                bra = cursor
                when (among_var) {
                    1 -> sliceDel()
                    2 -> sliceFrom("\u0BCD")
                    3 -> {
                        if (true) {
                            var v_3 = limit - cursor
                            lab2@ do {
                                if (!(eqSB("\u0BAE"))) {
                                    break@lab2
                                }
                                break@lab1
                            } while (false)
                            cursor = limit - v_3
                        }
                        sliceFrom("\u0BCD")
                    }
                    4 -> {
                        if (length < 7) {
                            break@lab1
                        }
                        sliceFrom("\u0BCD")
                    }
                    5 -> {
                        if (true) {
                            var v_4 = limit - cursor
                            lab3@ do {
                                if (findAmongB(A_18) == 0) {
                                    break@lab3
                                }
                                break@lab1
                            } while (false)
                            cursor = limit - v_4
                        }
                        sliceFrom("\u0BCD")
                    }
                    6 -> {
                        if (true) {
                            var v_5 = limit - cursor
                            lab4@ do {
                                if (findAmongB(A_19) == 0) {
                                    break@lab4
                                }
                                break@lab1
                            } while (false)
                            cursor = limit - v_5
                        }
                        sliceDel()
                    }
                    7 -> sliceFrom("\u0BBF")
                }
                cursor = limit - v_2
                break@lab0
            } while (false)
            cursor = limit - v_1
            var v_6 = limit - cursor
            ket = cursor
            if (!(eqSB("\u0BC8"))) {
                return false
            }
            lab5@ do {
                var v_7 = limit - cursor
                lab6@ do {
                    if (true) {
                        var v_8 = limit - cursor
                        lab7@ do {
                            if (findAmongB(A_21) == 0) {
                                break@lab7
                            }
                            break@lab6
                        } while (false)
                        cursor = limit - v_8
                    }
                    break@lab5
                } while (false)
                cursor = limit - v_7
                var v_9 = limit - cursor
                if (findAmongB(A_22) == 0) {
                    return false
                }
                if (!(eqSB("\u0BCD"))) {
                    return false
                }
                cursor = limit - v_9
            } while (false)
            bra = cursor
            sliceFrom("\u0BCD")
            cursor = limit - v_6
        } while (false)
        bFoundVetrumaiUrupu = true
        var v_10 = limit - cursor
        lab8@ do {
            ket = cursor
            if (!(eqSB("\u0BBF\u0BA9\u0BCD"))) {
                break@lab8
            }
            bra = cursor
            sliceFrom("\u0BCD")
        } while (false)
        cursor = limit - v_10
        cursor = limitBackward
        fixEndings()
        return true
    }

    private fun removeTenseSuffixes(): Boolean {
        bFoundAMatch = true
        loop0@ while (true) {
            var v_1 = cursor
            lab0@ do {
                if (!(bFoundAMatch)) {
                    break@lab0
                }
                var v_2 = cursor
                removeTenseSuffix()
                cursor = v_2
                continue@loop0
            } while (false)
            cursor = v_1
            break@loop0
        }
        return true
    }

    private fun removeTenseSuffix(): Boolean {
        var among_var = 0
        bFoundAMatch = false
        if (!hasMinLength()) {
            return false
        }
        limitBackward = cursor
        cursor = limit
        var v_1 = limit - cursor
        lab0@ do {
            var v_2 = limit - cursor
            ket = cursor
            among_var = findAmongB(A_25)
            if (among_var == 0) {
                break@lab0
            }
            bra = cursor
            when (among_var) {
                1 -> sliceDel()
                2 -> {
                    if (true) {
                        var v_3 = limit - cursor
                        lab1@ do {
                            if (findAmongB(A_23) == 0) {
                                break@lab1
                            }
                            break@lab0
                        } while (false)
                        cursor = limit - v_3
                    }
                    sliceDel()
                }
                3 -> {
                    if (true) {
                        var v_4 = limit - cursor
                        lab2@ do {
                            if (findAmongB(A_24) == 0) {
                                break@lab2
                            }
                            break@lab0
                        } while (false)
                        cursor = limit - v_4
                    }
                    sliceDel()
                }
                4 -> {
                    if (true) {
                        var v_5 = limit - cursor
                        lab3@ do {
                            if (!(eqSB("\u0B9A"))) {
                                break@lab3
                            }
                            break@lab0
                        } while (false)
                        cursor = limit - v_5
                    }
                    sliceFrom("\u0BCD")
                }
                5 -> sliceFrom("\u0BCD")
                6 -> {
                    var v_6 = limit - cursor
                    if (!(eqSB("\u0BCD"))) {
                        break@lab0
                    }
                    cursor = limit - v_6
                    sliceDel()
                }
            }
            bFoundAMatch = true
            cursor = limit - v_2
        } while (false)
        cursor = limit - v_1
        var v_7 = limit - cursor
        lab4@ do {
            ket = cursor
            if (findAmongB(A_26) == 0) {
                break@lab4
            }
            bra = cursor
            sliceDel()
            bFoundAMatch = true
        } while (false)
        cursor = limit - v_7
        cursor = limitBackward
        fixEndings()
        return true
    }

    override fun stem(): Boolean {
        bFoundVetrumaiUrupu = false
        var v_1 = cursor
        fixEnding()
        cursor = v_1
        if (!hasMinLength()) {
            return false
        }
        var v_2 = cursor
        removeQuestionPrefixes()
        cursor = v_2
        var v_3 = cursor
        removePronounPrefixes()
        cursor = v_3
        var v_4 = cursor
        removeQuestionSuffixes()
        cursor = v_4
        var v_5 = cursor
        removeUm()
        cursor = v_5
        var v_6 = cursor
        removeCommonWordEndings()
        cursor = v_6
        var v_7 = cursor
        removeVetrumaiUrupukal()
        cursor = v_7
        var v_8 = cursor
        removePluralSuffix()
        cursor = v_8
        var v_9 = cursor
        removeCommandSuffixes()
        cursor = v_9
        var v_10 = cursor
        removeTenseSuffixes()
        cursor = v_10
        return true
    }

    private companion object {
        val A_0 = arrayOf(
            Among("\u0BB5\u0BC1", -1, 3),
            Among("\u0BB5\u0BC2", -1, 4),
            Among("\u0BB5\u0BCA", -1, 2),
            Among("\u0BB5\u0BCB", -1, 1),
        )

        val A_1 = arrayOf(
            Among("\u0B95", -1, -1),
            Among("\u0B99", -1, -1),
            Among("\u0B9A", -1, -1),
            Among("\u0B9E", -1, -1),
            Among("\u0BA4", -1, -1),
            Among("\u0BA8", -1, -1),
            Among("\u0BAA", -1, -1),
            Among("\u0BAE", -1, -1),
            Among("\u0BAF", -1, -1),
            Among("\u0BB5", -1, -1),
        )

        val A_2 = arrayOf(
            Among("\u0BBF", -1, -1),
            Among("\u0BC0", -1, -1),
            Among("\u0BC8", -1, -1),
        )

        val A_3 = arrayOf(
            Among("\u0BBE", -1, -1),
            Among("\u0BBF", -1, -1),
            Among("\u0BC0", -1, -1),
            Among("\u0BC1", -1, -1),
            Among("\u0BC2", -1, -1),
            Among("\u0BC6", -1, -1),
            Among("\u0BC7", -1, -1),
            Among("\u0BC8", -1, -1),
        )

        val A_4 = arrayOf(
            Among("", -1, 2),
            Among("\u0BC8", 0, 1),
            Among("\u0BCD", 0, 1),
        )

        val A_5 = arrayOf(
            Among("\u0BA8\u0BCD\u0BA4", -1, 1),
            Among("\u0BAF", -1, 1),
            Among("\u0BB5", -1, 1),
            Among("\u0BA9\u0BC1", -1, 8),
            Among("\u0BC1\u0B95\u0BCD", -1, 7),
            Among("\u0BC1\u0B95\u0BCD\u0B95\u0BCD", -1, 7),
            Among("\u0B9F\u0BCD\u0B95\u0BCD", -1, 3),
            Among("\u0BB1\u0BCD\u0B95\u0BCD", -1, 4),
            Among("\u0B99\u0BCD", -1, 9),
            Among("\u0B9F\u0BCD\u0B9F\u0BCD", -1, 5),
            Among("\u0BA4\u0BCD\u0BA4\u0BCD", -1, 6),
            Among("\u0BA8\u0BCD\u0BA4\u0BCD", -1, 1),
            Among("\u0BA8\u0BCD", -1, 1),
            Among("\u0B9F\u0BCD\u0BAA\u0BCD", -1, 3),
            Among("\u0BAF\u0BCD", -1, 2),
            Among("\u0BA9\u0BCD\u0BB1\u0BCD", -1, 4),
            Among("\u0BB5\u0BCD", -1, 1),
        )

        val A_6 = arrayOf(
            Among("\u0B95", -1, -1),
            Among("\u0B9A", -1, -1),
            Among("\u0B9F", -1, -1),
            Among("\u0BA4", -1, -1),
            Among("\u0BAA", -1, -1),
            Among("\u0BB1", -1, -1),
        )

        val A_7 = arrayOf(
            Among("\u0B95", -1, -1),
            Among("\u0B9A", -1, -1),
            Among("\u0B9F", -1, -1),
            Among("\u0BA4", -1, -1),
            Among("\u0BAA", -1, -1),
            Among("\u0BB1", -1, -1),
        )

        val A_8 = arrayOf(
            Among("\u0B9E", -1, -1),
            Among("\u0BA3", -1, -1),
            Among("\u0BA8", -1, -1),
            Among("\u0BA9", -1, -1),
            Among("\u0BAE", -1, -1),
            Among("\u0BAF", -1, -1),
            Among("\u0BB0", -1, -1),
            Among("\u0BB2", -1, -1),
            Among("\u0BB3", -1, -1),
            Among("\u0BB4", -1, -1),
            Among("\u0BB5", -1, -1),
        )

        val A_9 = arrayOf(
            Among("\u0BBE", -1, -1),
            Among("\u0BBF", -1, -1),
            Among("\u0BC0", -1, -1),
            Among("\u0BC1", -1, -1),
            Among("\u0BC2", -1, -1),
            Among("\u0BC6", -1, -1),
            Among("\u0BC7", -1, -1),
            Among("\u0BC8", -1, -1),
            Among("\u0BCD", -1, -1),
        )

        val A_10 = arrayOf(
            Among("\u0B85", -1, -1),
            Among("\u0B87", -1, -1),
            Among("\u0B89", -1, -1),
        )

        val A_11 = arrayOf(
            Among("\u0B95", -1, -1),
            Among("\u0B99", -1, -1),
            Among("\u0B9A", -1, -1),
            Among("\u0B9E", -1, -1),
            Among("\u0BA4", -1, -1),
            Among("\u0BA8", -1, -1),
            Among("\u0BAA", -1, -1),
            Among("\u0BAE", -1, -1),
            Among("\u0BAF", -1, -1),
            Among("\u0BB5", -1, -1),
        )

        val A_12 = arrayOf(
            Among("\u0B95", -1, -1),
            Among("\u0B9A", -1, -1),
            Among("\u0B9F", -1, -1),
            Among("\u0BA4", -1, -1),
            Among("\u0BAA", -1, -1),
            Among("\u0BB1", -1, -1),
        )

        val A_13 = arrayOf(
            Among("\u0B95\u0BB3\u0BCD", -1, 4),
            Among("\u0BC1\u0B99\u0BCD\u0B95\u0BB3\u0BCD", 0, 1),
            Among("\u0B9F\u0BCD\u0B95\u0BB3\u0BCD", 0, 3),
            Among("\u0BB1\u0BCD\u0B95\u0BB3\u0BCD", 0, 2),
        )

        val A_14 = arrayOf(
            Among("\u0BBE", -1, -1),
            Among("\u0BC7", -1, -1),
            Among("\u0BCB", -1, -1),
        )

        val A_15 = arrayOf(
            Among("\u0BAA\u0BBF", -1, -1),
            Among("\u0BB5\u0BBF", -1, -1),
        )

        val A_16 = arrayOf(
            Among("\u0BBE", -1, -1),
            Among("\u0BBF", -1, -1),
            Among("\u0BC0", -1, -1),
            Among("\u0BC1", -1, -1),
            Among("\u0BC2", -1, -1),
            Among("\u0BC6", -1, -1),
            Among("\u0BC7", -1, -1),
            Among("\u0BC8", -1, -1),
        )

        val A_17 = arrayOf(
            Among("\u0BAA\u0B9F\u0BCD\u0B9F", -1, 3),
            Among("\u0BAA\u0B9F\u0BCD\u0B9F\u0BA3", -1, 3),
            Among("\u0BA4\u0BBE\u0BA9", -1, 3),
            Among("\u0BAA\u0B9F\u0BBF\u0BA4\u0BBE\u0BA9", 2, 3),
            Among("\u0BC6\u0BA9", -1, 1),
            Among("\u0BBE\u0B95\u0BBF\u0BAF", -1, 1),
            Among("\u0B95\u0BC1\u0BB0\u0BBF\u0BAF", -1, 3),
            Among("\u0BC1\u0B9F\u0BC8\u0BAF", -1, 1),
            Among("\u0BB2\u0BCD\u0BB2", -1, 2),
            Among("\u0BC1\u0BB3\u0BCD\u0BB3", -1, 1),
            Among("\u0BBE\u0B95\u0BBF", -1, 1),
            Among("\u0BAA\u0B9F\u0BBF", -1, 3),
            Among("\u0BBF\u0BA9\u0BCD\u0BB1\u0BBF", -1, 1),
            Among("\u0BAA\u0BB1\u0BCD\u0BB1\u0BBF", -1, 3),
            Among("\u0BAA\u0B9F\u0BC1", -1, 3),
            Among("\u0BB5\u0BBF\u0B9F\u0BC1", -1, 3),
            Among("\u0BAA\u0B9F\u0BCD\u0B9F\u0BC1", -1, 3),
            Among("\u0BB5\u0BBF\u0B9F\u0BCD\u0B9F\u0BC1", -1, 3),
            Among("\u0BAA\u0B9F\u0BCD\u0B9F\u0BA4\u0BC1", -1, 3),
            Among("\u0BC6\u0BA9\u0BCD\u0BB1\u0BC1", -1, 1),
            Among("\u0BC1\u0B9F\u0BC8", -1, 1),
            Among("\u0BBF\u0BB2\u0BCD\u0BB2\u0BC8", -1, 1),
            Among("\u0BC1\u0B9F\u0BA9\u0BCD", -1, 1),
            Among("\u0BBF\u0B9F\u0BAE\u0BCD", -1, 1),
            Among("\u0BC6\u0BB2\u0BCD\u0BB2\u0BBE\u0BAE\u0BCD", -1, 3),
            Among("\u0BC6\u0BA9\u0BC1\u0BAE\u0BCD", -1, 1),
        )

        val A_18 = arrayOf(
            Among("\u0BBE", -1, -1),
            Among("\u0BBF", -1, -1),
            Among("\u0BC0", -1, -1),
            Among("\u0BC1", -1, -1),
            Among("\u0BC2", -1, -1),
            Among("\u0BC6", -1, -1),
            Among("\u0BC7", -1, -1),
            Among("\u0BC8", -1, -1),
        )

        val A_19 = arrayOf(
            Among("\u0BBE", -1, -1),
            Among("\u0BBF", -1, -1),
            Among("\u0BC0", -1, -1),
            Among("\u0BC1", -1, -1),
            Among("\u0BC2", -1, -1),
            Among("\u0BC6", -1, -1),
            Among("\u0BC7", -1, -1),
            Among("\u0BC8", -1, -1),
        )

        val A_20 = arrayOf(
            Among("\u0BB5\u0BBF\u0B9F", -1, 2),
            Among("\u0BC0", -1, 7),
            Among("\u0BCA\u0B9F\u0BC1", -1, 2),
            Among("\u0BCB\u0B9F\u0BC1", -1, 2),
            Among("\u0BA4\u0BC1", -1, 6),
            Among("\u0BBF\u0BB0\u0BC1\u0BA8\u0BCD\u0BA4\u0BC1", 4, 2),
            Among("\u0BBF\u0BA9\u0BCD\u0BB1\u0BC1", -1, 2),
            Among("\u0BC1\u0B9F\u0BC8", -1, 2),
            Among("\u0BA9\u0BC8", -1, 1),
            Among("\u0B95\u0BA3\u0BCD", -1, 1),
            Among("\u0BBF\u0BA9\u0BCD", -1, 3),
            Among("\u0BAE\u0BC1\u0BA9\u0BCD", -1, 1),
            Among("\u0BBF\u0B9F\u0BAE\u0BCD", -1, 4),
            Among("\u0BBF\u0BB1\u0BCD", -1, 2),
            Among("\u0BAE\u0BC7\u0BB1\u0BCD", -1, 1),
            Among("\u0BB2\u0BCD", -1, 5),
            Among("\u0BBE\u0BAE\u0BB2\u0BCD", 15, 2),
            Among("\u0BBE\u0BB2\u0BCD", 15, 2),
            Among("\u0BBF\u0BB2\u0BCD", 15, 2),
            Among("\u0BAE\u0BC7\u0BB2\u0BCD", 15, 1),
            Among("\u0BC1\u0BB3\u0BCD", -1, 2),
            Among("\u0B95\u0BC0\u0BB4\u0BCD", -1, 1),
        )

        val A_21 = arrayOf(
            Among("\u0B95", -1, -1),
            Among("\u0B9A", -1, -1),
            Among("\u0B9F", -1, -1),
            Among("\u0BA4", -1, -1),
            Among("\u0BAA", -1, -1),
            Among("\u0BB1", -1, -1),
        )

        val A_22 = arrayOf(
            Among("\u0B95", -1, -1),
            Among("\u0B9A", -1, -1),
            Among("\u0B9F", -1, -1),
            Among("\u0BA4", -1, -1),
            Among("\u0BAA", -1, -1),
            Among("\u0BB1", -1, -1),
        )

        val A_23 = arrayOf(
            Among("\u0B85", -1, -1),
            Among("\u0B86", -1, -1),
            Among("\u0B87", -1, -1),
            Among("\u0B88", -1, -1),
            Among("\u0B89", -1, -1),
            Among("\u0B8A", -1, -1),
            Among("\u0B8E", -1, -1),
            Among("\u0B8F", -1, -1),
            Among("\u0B90", -1, -1),
            Among("\u0B92", -1, -1),
            Among("\u0B93", -1, -1),
            Among("\u0B94", -1, -1),
        )

        val A_24 = arrayOf(
            Among("\u0BBE", -1, -1),
            Among("\u0BBF", -1, -1),
            Among("\u0BC0", -1, -1),
            Among("\u0BC1", -1, -1),
            Among("\u0BC2", -1, -1),
            Among("\u0BC6", -1, -1),
            Among("\u0BC7", -1, -1),
            Among("\u0BC8", -1, -1),
        )

        val A_25 = arrayOf(
            Among("\u0B95", -1, 1),
            Among("\u0BA4", -1, 1),
            Among("\u0BA9", -1, 1),
            Among("\u0BAA", -1, 1),
            Among("\u0BAF", -1, 1),
            Among("\u0BBE", -1, 5),
            Among("\u0B95\u0BC1", -1, 6),
            Among("\u0BAA\u0B9F\u0BC1", -1, 1),
            Among("\u0BA4\u0BC1", -1, 3),
            Among("\u0BBF\u0BB1\u0BCD\u0BB1\u0BC1", -1, 1),
            Among("\u0BA9\u0BC8", -1, 1),
            Among("\u0BB5\u0BC8", -1, 1),
            Among("\u0BA9\u0BA9\u0BCD", -1, 1),
            Among("\u0BAA\u0BA9\u0BCD", -1, 1),
            Among("\u0BB5\u0BA9\u0BCD", -1, 2),
            Among("\u0BBE\u0BA9\u0BCD", -1, 4),
            Among("\u0BA9\u0BBE\u0BA9\u0BCD", 15, 1),
            Among("\u0BAE\u0BBF\u0BA9\u0BCD", -1, 1),
            Among("\u0BA9\u0BC6\u0BA9\u0BCD", -1, 1),
            Among("\u0BC7\u0BA9\u0BCD", -1, 5),
            Among("\u0BA9\u0BAE\u0BCD", -1, 1),
            Among("\u0BAA\u0BAE\u0BCD", -1, 1),
            Among("\u0BBE\u0BAE\u0BCD", -1, 5),
            Among("\u0B95\u0BC1\u0BAE\u0BCD", -1, 1),
            Among("\u0B9F\u0BC1\u0BAE\u0BCD", -1, 5),
            Among("\u0BA4\u0BC1\u0BAE\u0BCD", -1, 1),
            Among("\u0BB1\u0BC1\u0BAE\u0BCD", -1, 1),
            Among("\u0BC6\u0BAE\u0BCD", -1, 5),
            Among("\u0BC7\u0BAE\u0BCD", -1, 5),
            Among("\u0BCB\u0BAE\u0BCD", -1, 5),
            Among("\u0BBE\u0BAF\u0BCD", -1, 5),
            Among("\u0BA9\u0BB0\u0BCD", -1, 1),
            Among("\u0BAA\u0BB0\u0BCD", -1, 1),
            Among("\u0BC0\u0BAF\u0BB0\u0BCD", -1, 5),
            Among("\u0BB5\u0BB0\u0BCD", -1, 1),
            Among("\u0BBE\u0BB0\u0BCD", -1, 5),
            Among("\u0BA9\u0BBE\u0BB0\u0BCD", 35, 1),
            Among("\u0BAE\u0BBE\u0BB0\u0BCD", 35, 1),
            Among("\u0B95\u0BCA\u0BA3\u0BCD\u0B9F\u0BBF\u0BB0\u0BCD", -1, 1),
            Among("\u0BA9\u0BBF\u0BB0\u0BCD", -1, 5),
            Among("\u0BC0\u0BB0\u0BCD", -1, 5),
            Among("\u0BA9\u0BB3\u0BCD", -1, 1),
            Among("\u0BAA\u0BB3\u0BCD", -1, 1),
            Among("\u0BB5\u0BB3\u0BCD", -1, 1),
            Among("\u0BBE\u0BB3\u0BCD", -1, 5),
            Among("\u0BA9\u0BBE\u0BB3\u0BCD", 44, 1),
        )

        val A_26 = arrayOf(
            Among("\u0B95\u0BBF\u0BB1", -1, -1),
            Among("\u0B95\u0BBF\u0BA9\u0BCD\u0BB1", -1, -1),
            Among("\u0BBE\u0BA8\u0BBF\u0BA9\u0BCD\u0BB1", -1, -1),
            Among("\u0B95\u0BBF\u0BB1\u0BCD", -1, -1),
            Among("\u0B95\u0BBF\u0BA9\u0BCD\u0BB1\u0BCD", -1, -1),
            Among("\u0BBE\u0BA8\u0BBF\u0BA9\u0BCD\u0BB1\u0BCD", -1, -1),
        )
    }
}

/**
 * Snowball stemmer filter for Tamil matching Apache Lucene's
 * `SnowballFilter(TamilStemmer)`.
 */
public class TamilStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private val stemmer = TamilSnowballStemmer()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemmer.stemWord(token.term))
    }
}

/**
 * Tamil [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [DecimalDigitFilter] ->
 * [IndicNormalizationFilter] -> [StopFilter] -> [TamilStemFilter], matching Apache Lucene's
 * `TamilAnalyzer` (checking stem exclusions after digit folding and before Indic normalization).
 */
public class TamilAnalyzer(
    private val stopWords: Set<String> = TamilStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val stemmer = TamilSnowballStemmer()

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
        /** Returns the default stopword set for [TamilAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = TamilStopWords
    }
}
