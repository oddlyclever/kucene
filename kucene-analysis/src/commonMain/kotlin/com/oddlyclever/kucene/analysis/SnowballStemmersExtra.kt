package com.oddlyclever.kucene.analysis

/**
 * Pure Kotlin Multiplatform Snowball stemmers for Arabic, Greek, Hindi, and Indonesian.
 *
 * Ported directly from Apache Lucene 10.6.0's Snowball stemmer implementations so behavior
 * matches `org.apache.lucene.analysis.snowball.SnowballFilter` across all Kotlin Multiplatform targets.
 */
internal class ArabicSnowballStemmer : SnowballProgram() {
    private companion object {
        val a_0 = arrayOf(
            Among("\u0640", -1, 1),
            Among("\u064B", -1, 1),
            Among("\u064C", -1, 1),
            Among("\u064D", -1, 1),
            Among("\u064E", -1, 1),
            Among("\u064F", -1, 1),
            Among("\u0650", -1, 1),
            Among("\u0651", -1, 1),
            Among("\u0652", -1, 1),
            Among("\u0660", -1, 2),
            Among("\u0661", -1, 3),
            Among("\u0662", -1, 4),
            Among("\u0663", -1, 5),
            Among("\u0664", -1, 6),
            Among("\u0665", -1, 7),
            Among("\u0666", -1, 8),
            Among("\u0667", -1, 9),
            Among("\u0668", -1, 10),
            Among("\u0669", -1, 11),
            Among("\uFE80", -1, 12),
            Among("\uFE81", -1, 16),
            Among("\uFE82", -1, 16),
            Among("\uFE83", -1, 13),
            Among("\uFE84", -1, 13),
            Among("\uFE85", -1, 17),
            Among("\uFE86", -1, 17),
            Among("\uFE87", -1, 14),
            Among("\uFE88", -1, 14),
            Among("\uFE89", -1, 15),
            Among("\uFE8A", -1, 15),
            Among("\uFE8B", -1, 15),
            Among("\uFE8C", -1, 15),
            Among("\uFE8D", -1, 18),
            Among("\uFE8E", -1, 18),
            Among("\uFE8F", -1, 19),
            Among("\uFE90", -1, 19),
            Among("\uFE91", -1, 19),
            Among("\uFE92", -1, 19),
            Among("\uFE93", -1, 20),
            Among("\uFE94", -1, 20),
            Among("\uFE95", -1, 21),
            Among("\uFE96", -1, 21),
            Among("\uFE97", -1, 21),
            Among("\uFE98", -1, 21),
            Among("\uFE99", -1, 22),
            Among("\uFE9A", -1, 22),
            Among("\uFE9B", -1, 22),
            Among("\uFE9C", -1, 22),
            Among("\uFE9D", -1, 23),
            Among("\uFE9E", -1, 23),
            Among("\uFE9F", -1, 23),
            Among("\uFEA0", -1, 23),
            Among("\uFEA1", -1, 24),
            Among("\uFEA2", -1, 24),
            Among("\uFEA3", -1, 24),
            Among("\uFEA4", -1, 24),
            Among("\uFEA5", -1, 25),
            Among("\uFEA6", -1, 25),
            Among("\uFEA7", -1, 25),
            Among("\uFEA8", -1, 25),
            Among("\uFEA9", -1, 26),
            Among("\uFEAA", -1, 26),
            Among("\uFEAB", -1, 27),
            Among("\uFEAC", -1, 27),
            Among("\uFEAD", -1, 28),
            Among("\uFEAE", -1, 28),
            Among("\uFEAF", -1, 29),
            Among("\uFEB0", -1, 29),
            Among("\uFEB1", -1, 30),
            Among("\uFEB2", -1, 30),
            Among("\uFEB3", -1, 30),
            Among("\uFEB4", -1, 30),
            Among("\uFEB5", -1, 31),
            Among("\uFEB6", -1, 31),
            Among("\uFEB7", -1, 31),
            Among("\uFEB8", -1, 31),
            Among("\uFEB9", -1, 32),
            Among("\uFEBA", -1, 32),
            Among("\uFEBB", -1, 32),
            Among("\uFEBC", -1, 32),
            Among("\uFEBD", -1, 33),
            Among("\uFEBE", -1, 33),
            Among("\uFEBF", -1, 33),
            Among("\uFEC0", -1, 33),
            Among("\uFEC1", -1, 34),
            Among("\uFEC2", -1, 34),
            Among("\uFEC3", -1, 34),
            Among("\uFEC4", -1, 34),
            Among("\uFEC5", -1, 35),
            Among("\uFEC6", -1, 35),
            Among("\uFEC7", -1, 35),
            Among("\uFEC8", -1, 35),
            Among("\uFEC9", -1, 36),
            Among("\uFECA", -1, 36),
            Among("\uFECB", -1, 36),
            Among("\uFECC", -1, 36),
            Among("\uFECD", -1, 37),
            Among("\uFECE", -1, 37),
            Among("\uFECF", -1, 37),
            Among("\uFED0", -1, 37),
            Among("\uFED1", -1, 38),
            Among("\uFED2", -1, 38),
            Among("\uFED3", -1, 38),
            Among("\uFED4", -1, 38),
            Among("\uFED5", -1, 39),
            Among("\uFED6", -1, 39),
            Among("\uFED7", -1, 39),
            Among("\uFED8", -1, 39),
            Among("\uFED9", -1, 40),
            Among("\uFEDA", -1, 40),
            Among("\uFEDB", -1, 40),
            Among("\uFEDC", -1, 40),
            Among("\uFEDD", -1, 41),
            Among("\uFEDE", -1, 41),
            Among("\uFEDF", -1, 41),
            Among("\uFEE0", -1, 41),
            Among("\uFEE1", -1, 42),
            Among("\uFEE2", -1, 42),
            Among("\uFEE3", -1, 42),
            Among("\uFEE4", -1, 42),
            Among("\uFEE5", -1, 43),
            Among("\uFEE6", -1, 43),
            Among("\uFEE7", -1, 43),
            Among("\uFEE8", -1, 43),
            Among("\uFEE9", -1, 44),
            Among("\uFEEA", -1, 44),
            Among("\uFEEB", -1, 44),
            Among("\uFEEC", -1, 44),
            Among("\uFEED", -1, 45),
            Among("\uFEEE", -1, 45),
            Among("\uFEEF", -1, 46),
            Among("\uFEF0", -1, 46),
            Among("\uFEF1", -1, 47),
            Among("\uFEF2", -1, 47),
            Among("\uFEF3", -1, 47),
            Among("\uFEF4", -1, 47),
            Among("\uFEF5", -1, 51),
            Among("\uFEF6", -1, 51),
            Among("\uFEF7", -1, 49),
            Among("\uFEF8", -1, 49),
            Among("\uFEF9", -1, 50),
            Among("\uFEFA", -1, 50),
            Among("\uFEFB", -1, 48),
            Among("\uFEFC", -1, 48)
        )
        val a_1 = arrayOf(
            Among("\u0622", -1, 1),
            Among("\u0623", -1, 1),
            Among("\u0624", -1, 1),
            Among("\u0625", -1, 1),
            Among("\u0626", -1, 1)
        )
        val a_2 = arrayOf(
            Among("\u0622", -1, 1),
            Among("\u0623", -1, 1),
            Among("\u0624", -1, 2),
            Among("\u0625", -1, 1),
            Among("\u0626", -1, 3)
        )
        val a_3 = arrayOf(
            Among("\u0627\u0644", -1, 2),
            Among("\u0628\u0627\u0644", -1, 1),
            Among("\u0643\u0627\u0644", -1, 1),
            Among("\u0644\u0644", -1, 2)
        )
        val a_4 = arrayOf(
            Among("\u0623\u0622", -1, 2),
            Among("\u0623\u0623", -1, 1),
            Among("\u0623\u0624", -1, 1),
            Among("\u0623\u0625", -1, 4),
            Among("\u0623\u0627", -1, 3)
        )
        val a_5 = arrayOf(
            Among("\u0641", -1, 1),
            Among("\u0648", -1, 1)
        )
        val a_6 = arrayOf(
            Among("\u0627\u0644", -1, 2),
            Among("\u0628\u0627\u0644", -1, 1),
            Among("\u0643\u0627\u0644", -1, 1),
            Among("\u0644\u0644", -1, 2)
        )
        val a_7 = arrayOf(
            Among("\u0628", -1, 1),
            Among("\u0628\u0627", 0, -1),
            Among("\u0628\u0628", 0, 2),
            Among("\u0643\u0643", -1, 3)
        )
        val a_8 = arrayOf(
            Among("\u0633\u0623", -1, 4),
            Among("\u0633\u062A", -1, 2),
            Among("\u0633\u0646", -1, 3),
            Among("\u0633\u064A", -1, 1)
        )
        val a_9 = arrayOf(
            Among("\u062A\u0633\u062A", -1, 1),
            Among("\u0646\u0633\u062A", -1, 1),
            Among("\u064A\u0633\u062A", -1, 1)
        )
        val a_10 = arrayOf(
            Among("\u0643\u0645\u0627", -1, 3),
            Among("\u0647\u0645\u0627", -1, 3),
            Among("\u0646\u0627", -1, 2),
            Among("\u0647\u0627", -1, 2),
            Among("\u0643", -1, 1),
            Among("\u0643\u0645", -1, 2),
            Among("\u0647\u0645", -1, 2),
            Among("\u0647\u0646", -1, 2),
            Among("\u0647", -1, 1),
            Among("\u064A", -1, 1)
        )
        val a_11 = arrayOf(
            Among("\u0646", -1, 1)
        )
        val a_12 = arrayOf(
            Among("\u0627", -1, 1),
            Among("\u0648", -1, 1),
            Among("\u064A", -1, 1)
        )
        val a_13 = arrayOf(
            Among("\u0627\u062A", -1, 1)
        )
        val a_14 = arrayOf(
            Among("\u062A", -1, 1)
        )
        val a_15 = arrayOf(
            Among("\u0629", -1, 1)
        )
        val a_16 = arrayOf(
            Among("\u064A", -1, 1)
        )
        val a_17 = arrayOf(
            Among("\u0643\u0645\u0627", -1, 3),
            Among("\u0647\u0645\u0627", -1, 3),
            Among("\u0646\u0627", -1, 2),
            Among("\u0647\u0627", -1, 2),
            Among("\u0643", -1, 1),
            Among("\u0643\u0645", -1, 2),
            Among("\u0647\u0645", -1, 2),
            Among("\u0643\u0646", -1, 2),
            Among("\u0647\u0646", -1, 2),
            Among("\u0647", -1, 1),
            Among("\u0643\u0645\u0648", -1, 3),
            Among("\u0646\u064A", -1, 2)
        )
        val a_18 = arrayOf(
            Among("\u0627", -1, 1),
            Among("\u062A\u0627", 0, 2),
            Among("\u062A\u0645\u0627", 0, 4),
            Among("\u0646\u0627", 0, 2),
            Among("\u062A", -1, 1),
            Among("\u0646", -1, 1),
            Among("\u0627\u0646", 5, 3),
            Among("\u062A\u0646", 5, 2),
            Among("\u0648\u0646", 5, 3),
            Among("\u064A\u0646", 5, 3),
            Among("\u064A", -1, 1)
        )
        val a_19 = arrayOf(
            Among("\u0648\u0627", -1, 1),
            Among("\u062A\u0645", -1, 1)
        )
        val a_20 = arrayOf(
            Among("\u0648", -1, 1),
            Among("\u062A\u0645\u0648", 0, 2)
        )
        val a_21 = arrayOf(
            Among("\u0649", -1, 1)
        )
    }

    private var B_is_defined: Boolean = false
    private var B_is_verb: Boolean = false
    private var B_is_noun: Boolean = false

    private fun r_Normalize_pre(): Boolean {
        var among_var: Int = 0
        var v_1 = cursor
        lab0@ do {
            wloop1@ while (true) {
                var v_2 = cursor
                lab1@ do {
                    lab2@ do {
                        var v_3 = cursor
                        lab3@ do {
                            bra = cursor
                            among_var = findAmong(a_0)
                            if (among_var == 0) {
                                break@lab3
                            }
                            ket = cursor
                            when (among_var) {
                                1 -> {
                                    sliceDel()
                                }
                                2 -> {
                                    sliceFrom("0")
                                }
                                3 -> {
                                    sliceFrom("1")
                                }
                                4 -> {
                                    sliceFrom("2")
                                }
                                5 -> {
                                    sliceFrom("3")
                                }
                                6 -> {
                                    sliceFrom("4")
                                }
                                7 -> {
                                    sliceFrom("5")
                                }
                                8 -> {
                                    sliceFrom("6")
                                }
                                9 -> {
                                    sliceFrom("7")
                                }
                                10 -> {
                                    sliceFrom("8")
                                }
                                11 -> {
                                    sliceFrom("9")
                                }
                                12 -> {
                                    sliceFrom("\u0621")
                                }
                                13 -> {
                                    sliceFrom("\u0623")
                                }
                                14 -> {
                                    sliceFrom("\u0625")
                                }
                                15 -> {
                                    sliceFrom("\u0626")
                                }
                                16 -> {
                                    sliceFrom("\u0622")
                                }
                                17 -> {
                                    sliceFrom("\u0624")
                                }
                                18 -> {
                                    sliceFrom("\u0627")
                                }
                                19 -> {
                                    sliceFrom("\u0628")
                                }
                                20 -> {
                                    sliceFrom("\u0629")
                                }
                                21 -> {
                                    sliceFrom("\u062A")
                                }
                                22 -> {
                                    sliceFrom("\u062B")
                                }
                                23 -> {
                                    sliceFrom("\u062C")
                                }
                                24 -> {
                                    sliceFrom("\u062D")
                                }
                                25 -> {
                                    sliceFrom("\u062E")
                                }
                                26 -> {
                                    sliceFrom("\u062F")
                                }
                                27 -> {
                                    sliceFrom("\u0630")
                                }
                                28 -> {
                                    sliceFrom("\u0631")
                                }
                                29 -> {
                                    sliceFrom("\u0632")
                                }
                                30 -> {
                                    sliceFrom("\u0633")
                                }
                                31 -> {
                                    sliceFrom("\u0634")
                                }
                                32 -> {
                                    sliceFrom("\u0635")
                                }
                                33 -> {
                                    sliceFrom("\u0636")
                                }
                                34 -> {
                                    sliceFrom("\u0637")
                                }
                                35 -> {
                                    sliceFrom("\u0638")
                                }
                                36 -> {
                                    sliceFrom("\u0639")
                                }
                                37 -> {
                                    sliceFrom("\u063A")
                                }
                                38 -> {
                                    sliceFrom("\u0641")
                                }
                                39 -> {
                                    sliceFrom("\u0642")
                                }
                                40 -> {
                                    sliceFrom("\u0643")
                                }
                                41 -> {
                                    sliceFrom("\u0644")
                                }
                                42 -> {
                                    sliceFrom("\u0645")
                                }
                                43 -> {
                                    sliceFrom("\u0646")
                                }
                                44 -> {
                                    sliceFrom("\u0647")
                                }
                                45 -> {
                                    sliceFrom("\u0648")
                                }
                                46 -> {
                                    sliceFrom("\u0649")
                                }
                                47 -> {
                                    sliceFrom("\u064A")
                                }
                                48 -> {
                                    sliceFrom("\u0644\u0627")
                                }
                                49 -> {
                                    sliceFrom("\u0644\u0623")
                                }
                                50 -> {
                                    sliceFrom("\u0644\u0625")
                                }
                                51 -> {
                                    sliceFrom("\u0644\u0622")
                                }
                            }
                            break@lab2
                        } while (false)
                        cursor = v_3
                        if (cursor >= limit) {
                            break@lab1
                        }
                        cursor++
                    } while (false)
                    continue@wloop1
                } while (false)
                cursor = v_2
                break@wloop1
            }
        } while (false)
        cursor = v_1
        return true
    }

    private fun r_Normalize_post(): Boolean {
        var among_var: Int = 0
        var v_1 = cursor
        lab0@ do {
            limitBackward = cursor
            cursor = limit
            ket = cursor
            if (findAmongB(a_1) == 0) {
                break@lab0
            }
            bra = cursor
            sliceFrom("\u0621")
            cursor = limitBackward
        } while (false)
        cursor = v_1
        var v_2 = cursor
        lab1@ do {
            wloop2@ while (true) {
                var v_3 = cursor
                lab2@ do {
                    lab3@ do {
                        var v_4 = cursor
                        lab4@ do {
                            bra = cursor
                            among_var = findAmong(a_2)
                            if (among_var == 0) {
                                break@lab4
                            }
                            ket = cursor
                            when (among_var) {
                                1 -> {
                                    sliceFrom("\u0627")
                                }
                                2 -> {
                                    sliceFrom("\u0648")
                                }
                                3 -> {
                                    sliceFrom("\u064A")
                                }
                            }
                            break@lab3
                        } while (false)
                        cursor = v_4
                        if (cursor >= limit) {
                            break@lab2
                        }
                        cursor++
                    } while (false)
                    continue@wloop2
                } while (false)
                cursor = v_3
                break@wloop2
            }
        } while (false)
        cursor = v_2
        return true
    }

    private fun r_Checks1(): Boolean {
        var among_var: Int = 0
        bra = cursor
        among_var = findAmong(a_3)
        if (among_var == 0) {
            return false
        }
        ket = cursor
        when (among_var) {
            1 -> {
                if (length <= 4) {
                    return false
                }
                B_is_noun = true
                B_is_verb = false
                B_is_defined = true
            }
            2 -> {
                if (length <= 3) {
                    return false
                }
                B_is_noun = true
                B_is_verb = false
                B_is_defined = true
            }
        }
        return true
    }

    private fun r_Prefix_Step1(): Boolean {
        var among_var: Int = 0
        bra = cursor
        among_var = findAmong(a_4)
        if (among_var == 0) {
            return false
        }
        ket = cursor
        when (among_var) {
            1 -> {
                if (length <= 3) {
                    return false
                }
                sliceFrom("\u0623")
            }
            2 -> {
                if (length <= 3) {
                    return false
                }
                sliceFrom("\u0622")
            }
            3 -> {
                if (length <= 3) {
                    return false
                }
                sliceFrom("\u0627")
            }
            4 -> {
                if (length <= 3) {
                    return false
                }
                sliceFrom("\u0625")
            }
        }
        return true
    }

    private fun r_Prefix_Step2(): Boolean {
        bra = cursor
        if (findAmong(a_5) == 0) {
            return false
        }
        ket = cursor
        if (length <= 3) {
            return false
        }
        run {
            var v_1 = cursor
            lab0@ do {
                if (!(eqS("\u0627"))) {
                    break@lab0
                }
                return false
            } while (false)
            cursor = v_1
        }
        sliceDel()
        return true
    }

    private fun r_Prefix_Step3a_Noun(): Boolean {
        var among_var: Int = 0
        bra = cursor
        among_var = findAmong(a_6)
        if (among_var == 0) {
            return false
        }
        ket = cursor
        when (among_var) {
            1 -> {
                if (length <= 5) {
                    return false
                }
                sliceDel()
            }
            2 -> {
                if (length <= 4) {
                    return false
                }
                sliceDel()
            }
        }
        return true
    }

    private fun r_Prefix_Step3b_Noun(): Boolean {
        var among_var: Int = 0
        bra = cursor
        among_var = findAmong(a_7)
        if (among_var == 0) {
            return false
        }
        ket = cursor
        when (among_var) {
            1 -> {
                if (length <= 3) {
                    return false
                }
                sliceDel()
            }
            2 -> {
                if (length <= 3) {
                    return false
                }
                sliceFrom("\u0628")
            }
            3 -> {
                if (length <= 3) {
                    return false
                }
                sliceFrom("\u0643")
            }
        }
        return true
    }

    private fun r_Prefix_Step3_Verb(): Boolean {
        var among_var: Int = 0
        bra = cursor
        among_var = findAmong(a_8)
        if (among_var == 0) {
            return false
        }
        ket = cursor
        when (among_var) {
            1 -> {
                if (length <= 4) {
                    return false
                }
                sliceFrom("\u064A")
            }
            2 -> {
                if (length <= 4) {
                    return false
                }
                sliceFrom("\u062A")
            }
            3 -> {
                if (length <= 4) {
                    return false
                }
                sliceFrom("\u0646")
            }
            4 -> {
                if (length <= 4) {
                    return false
                }
                sliceFrom("\u0623")
            }
        }
        return true
    }

    private fun r_Prefix_Step4_Verb(): Boolean {
        bra = cursor
        if (findAmong(a_9) == 0) {
            return false
        }
        ket = cursor
        if (length <= 4) {
            return false
        }
        B_is_verb = true
        B_is_noun = false
        sliceFrom("\u0627\u0633\u062A")
        return true
    }

    private fun r_Suffix_Noun_Step1a(): Boolean {
        var among_var: Int = 0
        ket = cursor
        among_var = findAmongB(a_10)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> {
                if (length < 4) {
                    return false
                }
                sliceDel()
            }
            2 -> {
                if (length < 5) {
                    return false
                }
                sliceDel()
            }
            3 -> {
                if (length < 6) {
                    return false
                }
                sliceDel()
            }
        }
        return true
    }

    private fun r_Suffix_Noun_Step1b(): Boolean {
        ket = cursor
        if (findAmongB(a_11) == 0) {
            return false
        }
        bra = cursor
        if (length <= 5) {
            return false
        }
        sliceDel()
        return true
    }

    private fun r_Suffix_Noun_Step2a(): Boolean {
        ket = cursor
        if (findAmongB(a_12) == 0) {
            return false
        }
        bra = cursor
        if (length <= 4) {
            return false
        }
        sliceDel()
        return true
    }

    private fun r_Suffix_Noun_Step2b(): Boolean {
        ket = cursor
        if (findAmongB(a_13) == 0) {
            return false
        }
        bra = cursor
        if (length < 5) {
            return false
        }
        sliceDel()
        return true
    }

    private fun r_Suffix_Noun_Step2c1(): Boolean {
        ket = cursor
        if (findAmongB(a_14) == 0) {
            return false
        }
        bra = cursor
        if (length < 4) {
            return false
        }
        sliceDel()
        return true
    }

    private fun r_Suffix_Noun_Step2c2(): Boolean {
        ket = cursor
        if (findAmongB(a_15) == 0) {
            return false
        }
        bra = cursor
        if (length < 4) {
            return false
        }
        sliceDel()
        return true
    }

    private fun r_Suffix_Noun_Step3(): Boolean {
        ket = cursor
        if (findAmongB(a_16) == 0) {
            return false
        }
        bra = cursor
        if (length < 3) {
            return false
        }
        sliceDel()
        return true
    }

    private fun r_Suffix_Verb_Step1(): Boolean {
        var among_var: Int = 0
        ket = cursor
        among_var = findAmongB(a_17)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> {
                if (length < 4) {
                    return false
                }
                sliceDel()
            }
            2 -> {
                if (length < 5) {
                    return false
                }
                sliceDel()
            }
            3 -> {
                if (length < 6) {
                    return false
                }
                sliceDel()
            }
        }
        return true
    }

    private fun r_Suffix_Verb_Step2a(): Boolean {
        var among_var: Int = 0
        ket = cursor
        among_var = findAmongB(a_18)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> {
                if (length < 4) {
                    return false
                }
                sliceDel()
            }
            2 -> {
                if (length < 5) {
                    return false
                }
                sliceDel()
            }
            3 -> {
                if (length <= 5) {
                    return false
                }
                sliceDel()
            }
            4 -> {
                if (length < 6) {
                    return false
                }
                sliceDel()
            }
        }
        return true
    }

    private fun r_Suffix_Verb_Step2b(): Boolean {
        ket = cursor
        if (findAmongB(a_19) == 0) {
            return false
        }
        bra = cursor
        if (length < 5) {
            return false
        }
        sliceDel()
        return true
    }

    private fun r_Suffix_Verb_Step2c(): Boolean {
        var among_var: Int = 0
        ket = cursor
        among_var = findAmongB(a_20)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> {
                if (length < 4) {
                    return false
                }
                sliceDel()
            }
            2 -> {
                if (length < 6) {
                    return false
                }
                sliceDel()
            }
        }
        return true
    }

    private fun r_Suffix_All_alef_maqsura(): Boolean {
        ket = cursor
        if (findAmongB(a_21) == 0) {
            return false
        }
        bra = cursor
        sliceFrom("\u064A")
        return true
    }

    override fun stem(): Boolean {
        B_is_noun = true
        B_is_verb = true
        B_is_defined = false
        var v_1 = cursor
        r_Checks1()
        cursor = v_1
        r_Normalize_pre()
        limitBackward = cursor
        cursor = limit
        var v_3 = limit - cursor
        lab0@ do {
            lab1@ do {
                var v_4 = limit - cursor
                lab2@ do {
                    if (!(B_is_verb)) {
                        break@lab2
                    }
                    lab3@ do {
                        var v_5 = limit - cursor
                        lab4@ do {
                            run {
                                var v_6 = 1
                                wloop3@ while (true) {
                                    var v_7 = limit - cursor
                                    lab5@ do {
                                        if (!r_Suffix_Verb_Step1()) {
                                            break@lab5
                                        }
                                        v_6--
                                        continue@wloop3
                                    } while (false)
                                    cursor = limit - v_7
                                    break@wloop3
                                }
                                if (v_6 > 0) {
                                    break@lab4
                                }
                            }
                            lab6@ do {
                                var v_8 = limit - cursor
                                lab7@ do {
                                    if (!r_Suffix_Verb_Step2a()) {
                                        break@lab7
                                    }
                                    break@lab6
                                } while (false)
                                cursor = limit - v_8
                                lab8@ do {
                                    if (!r_Suffix_Verb_Step2c()) {
                                        break@lab8
                                    }
                                    break@lab6
                                } while (false)
                                cursor = limit - v_8
                                if (cursor <= limitBackward) {
                                    break@lab4
                                }
                                cursor--
                            } while (false)
                            break@lab3
                        } while (false)
                        cursor = limit - v_5
                        lab9@ do {
                            if (!r_Suffix_Verb_Step2b()) {
                                break@lab9
                            }
                            break@lab3
                        } while (false)
                        cursor = limit - v_5
                        if (!r_Suffix_Verb_Step2a()) {
                            break@lab2
                        }
                    } while (false)
                    break@lab1
                } while (false)
                cursor = limit - v_4
                lab10@ do {
                    if (!(B_is_noun)) {
                        break@lab10
                    }
                    var v_9 = limit - cursor
                    lab11@ do {
                        lab12@ do {
                            var v_10 = limit - cursor
                            lab13@ do {
                                if (!r_Suffix_Noun_Step2c2()) {
                                    break@lab13
                                }
                                break@lab12
                            } while (false)
                            cursor = limit - v_10
                            lab14@ do {
                                lab15@ do {
                                    if (!(B_is_defined)) {
                                        break@lab15
                                    }
                                    break@lab14
                                } while (false)
                                if (!r_Suffix_Noun_Step1a()) {
                                    break@lab14
                                }
                                lab16@ do {
                                    var v_12 = limit - cursor
                                    lab17@ do {
                                        if (!r_Suffix_Noun_Step2a()) {
                                            break@lab17
                                        }
                                        break@lab16
                                    } while (false)
                                    cursor = limit - v_12
                                    lab18@ do {
                                        if (!r_Suffix_Noun_Step2b()) {
                                            break@lab18
                                        }
                                        break@lab16
                                    } while (false)
                                    cursor = limit - v_12
                                    lab19@ do {
                                        if (!r_Suffix_Noun_Step2c1()) {
                                            break@lab19
                                        }
                                        break@lab16
                                    } while (false)
                                    cursor = limit - v_12
                                    if (cursor <= limitBackward) {
                                        break@lab14
                                    }
                                    cursor--
                                } while (false)
                                break@lab12
                            } while (false)
                            cursor = limit - v_10
                            lab20@ do {
                                if (!r_Suffix_Noun_Step1b()) {
                                    break@lab20
                                }
                                lab21@ do {
                                    var v_13 = limit - cursor
                                    lab22@ do {
                                        if (!r_Suffix_Noun_Step2a()) {
                                            break@lab22
                                        }
                                        break@lab21
                                    } while (false)
                                    cursor = limit - v_13
                                    lab23@ do {
                                        if (!r_Suffix_Noun_Step2b()) {
                                            break@lab23
                                        }
                                        break@lab21
                                    } while (false)
                                    cursor = limit - v_13
                                    if (!r_Suffix_Noun_Step2c1()) {
                                        break@lab20
                                    }
                                } while (false)
                                break@lab12
                            } while (false)
                            cursor = limit - v_10
                            lab24@ do {
                                lab25@ do {
                                    if (!(B_is_defined)) {
                                        break@lab25
                                    }
                                    break@lab24
                                } while (false)
                                if (!r_Suffix_Noun_Step2a()) {
                                    break@lab24
                                }
                                break@lab12
                            } while (false)
                            cursor = limit - v_10
                            if (!r_Suffix_Noun_Step2b()) {
                                cursor = limit - v_9
                                break@lab11
                            }
                        } while (false)
                    } while (false)
                    if (!r_Suffix_Noun_Step3()) {
                        break@lab10
                    }
                    break@lab1
                } while (false)
                cursor = limit - v_4
                if (!r_Suffix_All_alef_maqsura()) {
                    break@lab0
                }
            } while (false)
        } while (false)
        cursor = limit - v_3
        cursor = limitBackward
        var v_15 = cursor
        lab26@ do {
            var v_16 = cursor
            lab27@ do {
                if (!r_Prefix_Step1()) {
                    cursor = v_16
                    break@lab27
                }
            } while (false)
            var v_17 = cursor
            lab28@ do {
                if (!r_Prefix_Step2()) {
                    cursor = v_17
                    break@lab28
                }
            } while (false)
            lab29@ do {
                var v_18 = cursor
                lab30@ do {
                    if (!r_Prefix_Step3a_Noun()) {
                        break@lab30
                    }
                    break@lab29
                } while (false)
                cursor = v_18
                lab31@ do {
                    if (!(B_is_noun)) {
                        break@lab31
                    }
                    if (!r_Prefix_Step3b_Noun()) {
                        break@lab31
                    }
                    break@lab29
                } while (false)
                cursor = v_18
                if (!(B_is_verb)) {
                    break@lab26
                }
                var v_19 = cursor
                lab32@ do {
                    if (!r_Prefix_Step3_Verb()) {
                        cursor = v_19
                        break@lab32
                    }
                } while (false)
                if (!r_Prefix_Step4_Verb()) {
                    break@lab26
                }
            } while (false)
        } while (false)
        cursor = v_15
        r_Normalize_post()
        return true
    }
}

internal class GreekSnowballStemmer : SnowballProgram() {
    private companion object {
        val a_0 = arrayOf(
            Among("", -1, 25),
            Among("\u0386", 0, 1),
            Among("\u0388", 0, 5),
            Among("\u0389", 0, 7),
            Among("\u038A", 0, 9),
            Among("\u038C", 0, 15),
            Among("\u038E", 0, 20),
            Among("\u038F", 0, 24),
            Among("\u0390", 0, 7),
            Among("\u0391", 0, 1),
            Among("\u0392", 0, 2),
            Among("\u0393", 0, 3),
            Among("\u0394", 0, 4),
            Among("\u0395", 0, 5),
            Among("\u0396", 0, 6),
            Among("\u0397", 0, 7),
            Among("\u0398", 0, 8),
            Among("\u0399", 0, 9),
            Among("\u039A", 0, 10),
            Among("\u039B", 0, 11),
            Among("\u039C", 0, 12),
            Among("\u039D", 0, 13),
            Among("\u039E", 0, 14),
            Among("\u039F", 0, 15),
            Among("\u03A0", 0, 16),
            Among("\u03A1", 0, 17),
            Among("\u03A3", 0, 18),
            Among("\u03A4", 0, 19),
            Among("\u03A5", 0, 20),
            Among("\u03A6", 0, 21),
            Among("\u03A7", 0, 22),
            Among("\u03A8", 0, 23),
            Among("\u03A9", 0, 24),
            Among("\u03AA", 0, 9),
            Among("\u03AB", 0, 20),
            Among("\u03AC", 0, 1),
            Among("\u03AD", 0, 5),
            Among("\u03AE", 0, 7),
            Among("\u03AF", 0, 9),
            Among("\u03B0", 0, 20),
            Among("\u03C2", 0, 18),
            Among("\u03CA", 0, 7),
            Among("\u03CB", 0, 20),
            Among("\u03CC", 0, 15),
            Among("\u03CD", 0, 20),
            Among("\u03CE", 0, 24)
        )
        val a_1 = arrayOf(
            Among("\u03C3\u03BA\u03B1\u03B3\u03B9\u03B1", -1, 2),
            Among("\u03C6\u03B1\u03B3\u03B9\u03B1", -1, 1),
            Among("\u03BF\u03BB\u03BF\u03B3\u03B9\u03B1", -1, 3),
            Among("\u03C3\u03BF\u03B3\u03B9\u03B1", -1, 4),
            Among("\u03C4\u03B1\u03C4\u03BF\u03B3\u03B9\u03B1", -1, 5),
            Among("\u03BA\u03C1\u03B5\u03B1\u03C4\u03B1", -1, 6),
            Among("\u03C0\u03B5\u03C1\u03B1\u03C4\u03B1", -1, 7),
            Among("\u03C4\u03B5\u03C1\u03B1\u03C4\u03B1", -1, 8),
            Among("\u03B3\u03B5\u03B3\u03BF\u03BD\u03BF\u03C4\u03B1", -1, 11),
            Among("\u03BA\u03B1\u03B8\u03B5\u03C3\u03C4\u03C9\u03C4\u03B1", -1, 10),
            Among("\u03C6\u03C9\u03C4\u03B1", -1, 9),
            Among("\u03C0\u03B5\u03C1\u03B1\u03C4\u03B7", -1, 7),
            Among("\u03C3\u03BA\u03B1\u03B3\u03B9\u03C9\u03BD", -1, 2),
            Among("\u03C6\u03B1\u03B3\u03B9\u03C9\u03BD", -1, 1),
            Among("\u03BF\u03BB\u03BF\u03B3\u03B9\u03C9\u03BD", -1, 3),
            Among("\u03C3\u03BF\u03B3\u03B9\u03C9\u03BD", -1, 4),
            Among("\u03C4\u03B1\u03C4\u03BF\u03B3\u03B9\u03C9\u03BD", -1, 5),
            Among("\u03BA\u03C1\u03B5\u03B1\u03C4\u03C9\u03BD", -1, 6),
            Among("\u03C0\u03B5\u03C1\u03B1\u03C4\u03C9\u03BD", -1, 7),
            Among("\u03C4\u03B5\u03C1\u03B1\u03C4\u03C9\u03BD", -1, 8),
            Among("\u03B3\u03B5\u03B3\u03BF\u03BD\u03BF\u03C4\u03C9\u03BD", -1, 11),
            Among("\u03BA\u03B1\u03B8\u03B5\u03C3\u03C4\u03C9\u03C4\u03C9\u03BD", -1, 10),
            Among("\u03C6\u03C9\u03C4\u03C9\u03BD", -1, 9),
            Among("\u03BA\u03C1\u03B5\u03B1\u03C3", -1, 6),
            Among("\u03C0\u03B5\u03C1\u03B1\u03C3", -1, 7),
            Among("\u03C4\u03B5\u03C1\u03B1\u03C3", -1, 8),
            Among("\u03B3\u03B5\u03B3\u03BF\u03BD\u03BF\u03C3", -1, 11),
            Among("\u03BA\u03C1\u03B5\u03B1\u03C4\u03BF\u03C3", -1, 6),
            Among("\u03C0\u03B5\u03C1\u03B1\u03C4\u03BF\u03C3", -1, 7),
            Among("\u03C4\u03B5\u03C1\u03B1\u03C4\u03BF\u03C3", -1, 8),
            Among("\u03B3\u03B5\u03B3\u03BF\u03BD\u03BF\u03C4\u03BF\u03C3", -1, 11),
            Among("\u03BA\u03B1\u03B8\u03B5\u03C3\u03C4\u03C9\u03C4\u03BF\u03C3", -1, 10),
            Among("\u03C6\u03C9\u03C4\u03BF\u03C3", -1, 9),
            Among("\u03BA\u03B1\u03B8\u03B5\u03C3\u03C4\u03C9\u03C3", -1, 10),
            Among("\u03C6\u03C9\u03C3", -1, 9),
            Among("\u03C3\u03BA\u03B1\u03B3\u03B9\u03BF\u03C5", -1, 2),
            Among("\u03C6\u03B1\u03B3\u03B9\u03BF\u03C5", -1, 1),
            Among("\u03BF\u03BB\u03BF\u03B3\u03B9\u03BF\u03C5", -1, 3),
            Among("\u03C3\u03BF\u03B3\u03B9\u03BF\u03C5", -1, 4),
            Among("\u03C4\u03B1\u03C4\u03BF\u03B3\u03B9\u03BF\u03C5", -1, 5)
        )
        val a_2 = arrayOf(
            Among("\u03C0\u03B1", -1, 1),
            Among("\u03BE\u03B1\u03BD\u03B1\u03C0\u03B1", 0, 1),
            Among("\u03B5\u03C0\u03B1", 0, 1),
            Among("\u03C0\u03B5\u03C1\u03B9\u03C0\u03B1", 0, 1),
            Among("\u03B1\u03BD\u03B1\u03BC\u03C0\u03B1", 0, 1),
            Among("\u03B5\u03BC\u03C0\u03B1", 0, 1),
            Among("\u03B2", -1, 2),
            Among("\u03B4\u03B1\u03BD\u03B5", -1, 1),
            Among("\u03B2\u03B1\u03B8\u03C5\u03C1\u03B9", -1, 2),
            Among("\u03B2\u03B1\u03C1\u03BA", -1, 2),
            Among("\u03BC\u03B1\u03C1\u03BA", -1, 2),
            Among("\u03BB", -1, 2),
            Among("\u03BC", -1, 2),
            Among("\u03BA\u03BF\u03C1\u03BD", -1, 2),
            Among("\u03B1\u03B8\u03C1\u03BF", -1, 1),
            Among("\u03C3\u03C5\u03BD\u03B1\u03B8\u03C1\u03BF", 14, 1),
            Among("\u03C0", -1, 2),
            Among("\u03B9\u03BC\u03C0", 16, 2),
            Among("\u03C1", -1, 2),
            Among("\u03BC\u03B1\u03C1", 18, 2),
            Among("\u03B1\u03BC\u03C0\u03B1\u03C1", 18, 2),
            Among("\u03B3\u03BA\u03C1", 18, 2),
            Among("\u03B2\u03BF\u03BB\u03B2\u03BF\u03C1", 18, 2),
            Among("\u03B3\u03BB\u03C5\u03BA\u03BF\u03C1", 18, 2),
            Among("\u03C0\u03B9\u03C0\u03B5\u03C1\u03BF\u03C1", 18, 2),
            Among("\u03C0\u03C1", 18, 2),
            Among("\u03BC\u03C0\u03C1", 25, 2),
            Among("\u03B1\u03C1\u03C1", 18, 2),
            Among("\u03B3\u03BB\u03C5\u03BA\u03C5\u03C1", 18, 2),
            Among("\u03C0\u03BF\u03BB\u03C5\u03C1", 18, 2),
            Among("\u03BB\u03BF\u03C5", -1, 2)
        )
        val a_3 = arrayOf(
            Among("\u03B9\u03B6\u03B1", -1, 1),
            Among("\u03B9\u03B6\u03B5", -1, 1),
            Among("\u03B9\u03B6\u03B1\u03BC\u03B5", -1, 1),
            Among("\u03B9\u03B6\u03BF\u03C5\u03BC\u03B5", -1, 1),
            Among("\u03B9\u03B6\u03B1\u03BD\u03B5", -1, 1),
            Among("\u03B9\u03B6\u03BF\u03C5\u03BD\u03B5", -1, 1),
            Among("\u03B9\u03B6\u03B1\u03C4\u03B5", -1, 1),
            Among("\u03B9\u03B6\u03B5\u03C4\u03B5", -1, 1),
            Among("\u03B9\u03B6\u03B5\u03B9", -1, 1),
            Among("\u03B9\u03B6\u03B1\u03BD", -1, 1),
            Among("\u03B9\u03B6\u03BF\u03C5\u03BD", -1, 1),
            Among("\u03B9\u03B6\u03B5\u03C3", -1, 1),
            Among("\u03B9\u03B6\u03B5\u03B9\u03C3", -1, 1),
            Among("\u03B9\u03B6\u03C9", -1, 1)
        )
        val a_4 = arrayOf(
            Among("\u03B2\u03B9", -1, 1),
            Among("\u03BB\u03B9", -1, 1),
            Among("\u03B1\u03BB", -1, 1),
            Among("\u03B5\u03BD", -1, 1),
            Among("\u03C3", -1, 1),
            Among("\u03C7", -1, 1),
            Among("\u03C5\u03C8", -1, 1),
            Among("\u03B6\u03C9", -1, 1)
        )
        val a_5 = arrayOf(
            Among("\u03C9\u03B8\u03B7\u03BA\u03B1", -1, 1),
            Among("\u03C9\u03B8\u03B7\u03BA\u03B5", -1, 1),
            Among("\u03C9\u03B8\u03B7\u03BA\u03B1\u03BC\u03B5", -1, 1),
            Among("\u03C9\u03B8\u03B7\u03BA\u03B1\u03BD\u03B5", -1, 1),
            Among("\u03C9\u03B8\u03B7\u03BA\u03B1\u03C4\u03B5", -1, 1),
            Among("\u03C9\u03B8\u03B7\u03BA\u03B1\u03BD", -1, 1),
            Among("\u03C9\u03B8\u03B7\u03BA\u03B5\u03C3", -1, 1)
        )
        val a_6 = arrayOf(
            Among("\u03BE\u03B1\u03BD\u03B1\u03C0\u03B1", -1, 1),
            Among("\u03B5\u03C0\u03B1", -1, 1),
            Among("\u03C0\u03B5\u03C1\u03B9\u03C0\u03B1", -1, 1),
            Among("\u03B1\u03BD\u03B1\u03BC\u03C0\u03B1", -1, 1),
            Among("\u03B5\u03BC\u03C0\u03B1", -1, 1),
            Among("\u03C7\u03B1\u03C1\u03C4\u03BF\u03C0\u03B1", -1, 1),
            Among("\u03B5\u03BE\u03B1\u03C1\u03C7\u03B1", -1, 1),
            Among("\u03B3\u03B5", -1, 2),
            Among("\u03B3\u03BA\u03B5", -1, 2),
            Among("\u03BA\u03BB\u03B5", -1, 1),
            Among("\u03B5\u03BA\u03BB\u03B5", 9, 1),
            Among("\u03B1\u03C0\u03B5\u03BA\u03BB\u03B5", 10, 1),
            Among("\u03B1\u03C0\u03BF\u03BA\u03BB\u03B5", 9, 1),
            Among("\u03B5\u03C3\u03C9\u03BA\u03BB\u03B5", 9, 1),
            Among("\u03B4\u03B1\u03BD\u03B5", -1, 1),
            Among("\u03C0\u03B5", -1, 1),
            Among("\u03B5\u03C0\u03B5", 15, 1),
            Among("\u03BC\u03B5\u03C4\u03B5\u03C0\u03B5", 16, 1),
            Among("\u03B5\u03C3\u03B5", -1, 1),
            Among("\u03B3\u03BA", -1, 2),
            Among("\u03BC", -1, 2),
            Among("\u03C0\u03BF\u03C5\u03BA\u03B1\u03BC", 20, 2),
            Among("\u03BA\u03BF\u03BC", 20, 2),
            Among("\u03B1\u03BD", -1, 2),
            Among("\u03BF\u03BB\u03BF", -1, 2),
            Among("\u03B1\u03B8\u03C1\u03BF", -1, 1),
            Among("\u03C3\u03C5\u03BD\u03B1\u03B8\u03C1\u03BF", 25, 1),
            Among("\u03C0", -1, 2),
            Among("\u03BB\u03B1\u03C1", -1, 2),
            Among("\u03B4\u03B7\u03BC\u03BF\u03BA\u03C1\u03B1\u03C4", -1, 2),
            Among("\u03B1\u03C6", -1, 2),
            Among("\u03B3\u03B9\u03B3\u03B1\u03BD\u03C4\u03BF\u03B1\u03C6", 30, 2)
        )
        val a_7 = arrayOf(
            Among("\u03B9\u03C3\u03B1", -1, 1),
            Among("\u03B9\u03C3\u03B1\u03BC\u03B5", -1, 1),
            Among("\u03B9\u03C3\u03B1\u03BD\u03B5", -1, 1),
            Among("\u03B9\u03C3\u03B5", -1, 1),
            Among("\u03B9\u03C3\u03B1\u03C4\u03B5", -1, 1),
            Among("\u03B9\u03C3\u03B1\u03BD", -1, 1),
            Among("\u03B9\u03C3\u03B5\u03C3", -1, 1)
        )
        val a_8 = arrayOf(
            Among("\u03BE\u03B1\u03BD\u03B1\u03C0\u03B1", -1, 1),
            Among("\u03B5\u03C0\u03B1", -1, 1),
            Among("\u03C0\u03B5\u03C1\u03B9\u03C0\u03B1", -1, 1),
            Among("\u03B1\u03BD\u03B1\u03BC\u03C0\u03B1", -1, 1),
            Among("\u03B5\u03BC\u03C0\u03B1", -1, 1),
            Among("\u03C7\u03B1\u03C1\u03C4\u03BF\u03C0\u03B1", -1, 1),
            Among("\u03B5\u03BE\u03B1\u03C1\u03C7\u03B1", -1, 1),
            Among("\u03BA\u03BB\u03B5", -1, 1),
            Among("\u03B5\u03BA\u03BB\u03B5", 7, 1),
            Among("\u03B1\u03C0\u03B5\u03BA\u03BB\u03B5", 8, 1),
            Among("\u03B1\u03C0\u03BF\u03BA\u03BB\u03B5", 7, 1),
            Among("\u03B5\u03C3\u03C9\u03BA\u03BB\u03B5", 7, 1),
            Among("\u03B4\u03B1\u03BD\u03B5", -1, 1),
            Among("\u03C0\u03B5", -1, 1),
            Among("\u03B5\u03C0\u03B5", 13, 1),
            Among("\u03BC\u03B5\u03C4\u03B5\u03C0\u03B5", 14, 1),
            Among("\u03B5\u03C3\u03B5", -1, 1),
            Among("\u03B1\u03B8\u03C1\u03BF", -1, 1),
            Among("\u03C3\u03C5\u03BD\u03B1\u03B8\u03C1\u03BF", 17, 1)
        )
        val a_9 = arrayOf(
            Among("\u03B9\u03C3\u03BF\u03C5\u03BC\u03B5", -1, 1),
            Among("\u03B9\u03C3\u03BF\u03C5\u03BD\u03B5", -1, 1),
            Among("\u03B9\u03C3\u03B5\u03C4\u03B5", -1, 1),
            Among("\u03B9\u03C3\u03B5\u03B9", -1, 1),
            Among("\u03B9\u03C3\u03BF\u03C5\u03BD", -1, 1),
            Among("\u03B9\u03C3\u03B5\u03B9\u03C3", -1, 1),
            Among("\u03B9\u03C3\u03C9", -1, 1)
        )
        val a_10 = arrayOf(
            Among("\u03B1\u03C4\u03B1", -1, 2),
            Among("\u03C6\u03B1", -1, 2),
            Among("\u03B7\u03C6\u03B1", 1, 2),
            Among("\u03BC\u03B5\u03B3", -1, 2),
            Among("\u03BB\u03C5\u03B3", -1, 2),
            Among("\u03B7\u03B4", -1, 2),
            Among("\u03BA\u03BB\u03B5", -1, 1),
            Among("\u03B5\u03C3\u03C9\u03BA\u03BB\u03B5", 6, 1),
            Among("\u03C0\u03BB\u03B5", -1, 1),
            Among("\u03B4\u03B1\u03BD\u03B5", -1, 1),
            Among("\u03C3\u03B5", -1, 1),
            Among("\u03B1\u03C3\u03B5", 10, 1),
            Among("\u03BA\u03B1\u03B8", -1, 2),
            Among("\u03B5\u03C7\u03B8", -1, 2),
            Among("\u03BA\u03B1\u03BA", -1, 2),
            Among("\u03BC\u03B1\u03BA", -1, 2),
            Among("\u03C3\u03BA", -1, 2),
            Among("\u03C6\u03B9\u03BB", -1, 2),
            Among("\u03BA\u03C5\u03BB", -1, 2),
            Among("\u03BC", -1, 2),
            Among("\u03B3\u03B5\u03BC", 19, 2),
            Among("\u03B1\u03C7\u03BD", -1, 2),
            Among("\u03C3\u03C5\u03BD\u03B1\u03B8\u03C1\u03BF", -1, 1),
            Among("\u03C0", -1, 2),
            Among("\u03B1\u03C0", 23, 2),
            Among("\u03B5\u03BC\u03C0", 23, 2),
            Among("\u03B5\u03C5\u03C0", 23, 2),
            Among("\u03B1\u03C1", -1, 2),
            Among("\u03B1\u03BF\u03C1", -1, 2),
            Among("\u03B3\u03C5\u03C1", -1, 2),
            Among("\u03C7\u03C1", -1, 2),
            Among("\u03C7\u03C9\u03C1", -1, 2),
            Among("\u03BA\u03C4", -1, 2),
            Among("\u03B1\u03BA\u03C4", 32, 2),
            Among("\u03C7\u03C4", -1, 2),
            Among("\u03B1\u03C7\u03C4", 34, 2),
            Among("\u03C4\u03B1\u03C7", -1, 2),
            Among("\u03C3\u03C7", -1, 2),
            Among("\u03B1\u03C3\u03C7", 37, 2),
            Among("\u03C5\u03C8", -1, 2)
        )
        val a_11 = arrayOf(
            Among("\u03B9\u03C3\u03C4\u03B1", -1, 1),
            Among("\u03B9\u03C3\u03C4\u03B5", -1, 1),
            Among("\u03B9\u03C3\u03C4\u03B7", -1, 1),
            Among("\u03B9\u03C3\u03C4\u03BF\u03B9", -1, 1),
            Among("\u03B9\u03C3\u03C4\u03C9\u03BD", -1, 1),
            Among("\u03B9\u03C3\u03C4\u03BF", -1, 1),
            Among("\u03B9\u03C3\u03C4\u03B5\u03C3", -1, 1),
            Among("\u03B9\u03C3\u03C4\u03B7\u03C3", -1, 1),
            Among("\u03B9\u03C3\u03C4\u03BF\u03C3", -1, 1),
            Among("\u03B9\u03C3\u03C4\u03BF\u03C5\u03C3", -1, 1),
            Among("\u03B9\u03C3\u03C4\u03BF\u03C5", -1, 1)
        )
        val a_12 = arrayOf(
            Among("\u03B5\u03B3\u03BA\u03BB\u03B5", -1, 1),
            Among("\u03B1\u03C0\u03BF\u03BA\u03BB\u03B5", -1, 1),
            Among("\u03B4\u03B1\u03BD\u03B5", -1, 2),
            Among("\u03B1\u03BD\u03C4\u03B9\u03B4\u03B1\u03BD\u03B5", 2, 2),
            Among("\u03C3\u03B5", -1, 1),
            Among("\u03BC\u03B5\u03C4\u03B1\u03C3\u03B5", 4, 1),
            Among("\u03BC\u03B9\u03BA\u03C1\u03BF\u03C3\u03B5", 4, 1)
        )
        val a_13 = arrayOf(
            Among("\u03B1\u03C4\u03BF\u03BC\u03B9\u03BA", -1, 2),
            Among("\u03B5\u03B8\u03BD\u03B9\u03BA", -1, 4),
            Among("\u03C4\u03BF\u03C0\u03B9\u03BA", -1, 7),
            Among("\u03B5\u03BA\u03BB\u03B5\u03BA\u03C4\u03B9\u03BA", -1, 5),
            Among("\u03C3\u03BA\u03B5\u03C0\u03C4\u03B9\u03BA", -1, 6),
            Among("\u03B3\u03BD\u03C9\u03C3\u03C4\u03B9\u03BA", -1, 3),
            Among("\u03B1\u03B3\u03BD\u03C9\u03C3\u03C4\u03B9\u03BA", 5, 1),
            Among("\u03B1\u03BB\u03B5\u03BE\u03B1\u03BD\u03B4\u03C1\u03B9\u03BD", -1, 8),
            Among("\u03B8\u03B5\u03B1\u03C4\u03C1\u03B9\u03BD", -1, 10),
            Among("\u03B2\u03C5\u03B6\u03B1\u03BD\u03C4\u03B9\u03BD", -1, 9)
        )
        val a_14 = arrayOf(
            Among("\u03B9\u03C3\u03BC\u03BF\u03B9", -1, 1),
            Among("\u03B9\u03C3\u03BC\u03C9\u03BD", -1, 1),
            Among("\u03B9\u03C3\u03BC\u03BF", -1, 1),
            Among("\u03B9\u03C3\u03BC\u03BF\u03C3", -1, 1),
            Among("\u03B9\u03C3\u03BC\u03BF\u03C5\u03C3", -1, 1),
            Among("\u03B9\u03C3\u03BC\u03BF\u03C5", -1, 1)
        )
        val a_15 = arrayOf(
            Among("\u03C3", -1, 1),
            Among("\u03C7", -1, 1)
        )
        val a_16 = arrayOf(
            Among("\u03BF\u03C5\u03B4\u03B1\u03BA\u03B9\u03B1", -1, 1),
            Among("\u03B1\u03C1\u03B1\u03BA\u03B9\u03B1", -1, 1),
            Among("\u03BF\u03C5\u03B4\u03B1\u03BA\u03B9", -1, 1),
            Among("\u03B1\u03C1\u03B1\u03BA\u03B9", -1, 1)
        )
        val a_17 = arrayOf(
            Among("\u03B2", -1, 2),
            Among("\u03B2\u03B1\u03BC\u03B2", 0, 1),
            Among("\u03C3\u03BB\u03BF\u03B2", 0, 1),
            Among("\u03C4\u03C3\u03B5\u03C7\u03BF\u03C3\u03BB\u03BF\u03B2", 2, 1),
            Among("\u03BA\u03B1\u03C1\u03B4", -1, 2),
            Among("\u03B6", -1, 2),
            Among("\u03C4\u03B6", 5, 1),
            Among("\u03BA", -1, 1),
            Among("\u03BA\u03B1\u03C0\u03B1\u03BA", 7, 1),
            Among("\u03C3\u03BF\u03BA", 7, 1),
            Among("\u03C3\u03BA", 7, 1),
            Among("\u03B2\u03B1\u03BB", -1, 2),
            Among("\u03BC\u03B1\u03BB", -1, 1),
            Among("\u03B3\u03BB", -1, 2),
            Among("\u03C4\u03C1\u03B9\u03C0\u03BF\u03BB", -1, 2),
            Among("\u03C0\u03BB", -1, 1),
            Among("\u03BB\u03BF\u03C5\u03BB", -1, 1),
            Among("\u03C6\u03C5\u03BB", -1, 1),
            Among("\u03BA\u03B1\u03B9\u03BC", -1, 1),
            Among("\u03BA\u03BB\u03B9\u03BC", -1, 1),
            Among("\u03C6\u03B1\u03C1\u03BC", -1, 1),
            Among("\u03B3\u03B9\u03B1\u03BD", -1, 2),
            Among("\u03C3\u03C0\u03B1\u03BD", -1, 1),
            Among("\u03B7\u03B3\u03BF\u03C5\u03BC\u03B5\u03BD", -1, 2),
            Among("\u03BA\u03BF\u03BD", -1, 1),
            Among("\u03BC\u03B1\u03BA\u03C1\u03C5\u03BD", -1, 2),
            Among("\u03C0", -1, 2),
            Among("\u03BA\u03B1\u03C4\u03C1\u03B1\u03C0", 26, 1),
            Among("\u03C1", -1, 1),
            Among("\u03B2\u03C1", 28, 1),
            Among("\u03BB\u03B1\u03B2\u03C1", 29, 1),
            Among("\u03B1\u03BC\u03B2\u03C1", 29, 1),
            Among("\u03BC\u03B5\u03C1", 28, 1),
            Among("\u03C0\u03B1\u03C4\u03B5\u03C1", 28, 2),
            Among("\u03B1\u03BD\u03B8\u03C1", 28, 1),
            Among("\u03BA\u03BF\u03C1", 28, 1),
            Among("\u03C3", -1, 1),
            Among("\u03BD\u03B1\u03B3\u03BA\u03B1\u03C3", 36, 1),
            Among("\u03C4\u03BF\u03C3", 36, 2),
            Among("\u03BC\u03BF\u03C5\u03C3\u03C4", -1, 1),
            Among("\u03C1\u03C5", -1, 1),
            Among("\u03C6", -1, 1),
            Among("\u03C3\u03C6", 41, 1),
            Among("\u03B1\u03BB\u03B9\u03C3\u03C6", 42, 1),
            Among("\u03BD\u03C5\u03C6", 41, 2),
            Among("\u03C7", -1, 1)
        )
        val a_18 = arrayOf(
            Among("\u03B1\u03BA\u03B9\u03B1", -1, 1),
            Among("\u03B1\u03C1\u03B1\u03BA\u03B9\u03B1", 0, 1),
            Among("\u03B9\u03C4\u03C3\u03B1", -1, 1),
            Among("\u03B1\u03BA\u03B9", -1, 1),
            Among("\u03B1\u03C1\u03B1\u03BA\u03B9", 3, 1),
            Among("\u03B9\u03C4\u03C3\u03C9\u03BD", -1, 1),
            Among("\u03B9\u03C4\u03C3\u03B1\u03C3", -1, 1),
            Among("\u03B9\u03C4\u03C3\u03B5\u03C3", -1, 1)
        )
        val a_19 = arrayOf(
            Among("\u03C8\u03B1\u03BB", -1, 1),
            Among("\u03B1\u03B9\u03C6\u03BD", -1, 1),
            Among("\u03BF\u03BB\u03BF", -1, 1),
            Among("\u03B9\u03C1", -1, 1)
        )
        val a_20 = arrayOf(
            Among("\u03B5", -1, 1),
            Among("\u03C0\u03B1\u03B9\u03C7\u03BD", -1, 1)
        )
        val a_21 = arrayOf(
            Among("\u03B9\u03B4\u03B9\u03B1", -1, 1),
            Among("\u03B9\u03B4\u03B9\u03C9\u03BD", -1, 1),
            Among("\u03B9\u03B4\u03B9\u03BF", -1, 1)
        )
        val a_22 = arrayOf(
            Among("\u03B9\u03B2", -1, 1),
            Among("\u03B4", -1, 1),
            Among("\u03C6\u03C1\u03B1\u03B3\u03BA", -1, 1),
            Among("\u03BB\u03C5\u03BA", -1, 1),
            Among("\u03BF\u03B2\u03B5\u03BB", -1, 1),
            Among("\u03BC\u03B7\u03BD", -1, 1),
            Among("\u03C1", -1, 1)
        )
        val a_23 = arrayOf(
            Among("\u03B9\u03C3\u03BA\u03B5", -1, 1),
            Among("\u03B9\u03C3\u03BA\u03BF", -1, 1),
            Among("\u03B9\u03C3\u03BA\u03BF\u03C3", -1, 1),
            Among("\u03B9\u03C3\u03BA\u03BF\u03C5", -1, 1)
        )
        val a_24 = arrayOf(
            Among("\u03B1\u03B4\u03C9\u03BD", -1, 1),
            Among("\u03B1\u03B4\u03B5\u03C3", -1, 1)
        )
        val a_25 = arrayOf(
            Among("\u03B3\u03B9\u03B1\u03B3\u03B9", -1, -1),
            Among("\u03B8\u03B5\u03B9", -1, -1),
            Among("\u03BF\u03BA", -1, -1),
            Among("\u03BC\u03B1\u03BC", -1, -1),
            Among("\u03BC\u03B1\u03BD", -1, -1),
            Among("\u03BC\u03C0\u03B1\u03BC\u03C0", -1, -1),
            Among("\u03C0\u03B5\u03B8\u03B5\u03C1", -1, -1),
            Among("\u03C0\u03B1\u03C4\u03B5\u03C1", -1, -1),
            Among("\u03BA\u03C5\u03C1", -1, -1),
            Among("\u03BD\u03C4\u03B1\u03BD\u03C4", -1, -1)
        )
        val a_26 = arrayOf(
            Among("\u03B5\u03B4\u03C9\u03BD", -1, 1),
            Among("\u03B5\u03B4\u03B5\u03C3", -1, 1)
        )
        val a_27 = arrayOf(
            Among("\u03BC\u03B9\u03BB", -1, 1),
            Among("\u03B4\u03B1\u03C0", -1, 1),
            Among("\u03B3\u03B7\u03C0", -1, 1),
            Among("\u03B9\u03C0", -1, 1),
            Among("\u03B5\u03BC\u03C0", -1, 1),
            Among("\u03BF\u03C0", -1, 1),
            Among("\u03BA\u03C1\u03B1\u03C3\u03C0", -1, 1),
            Among("\u03C5\u03C0", -1, 1)
        )
        val a_28 = arrayOf(
            Among("\u03BF\u03C5\u03B4\u03C9\u03BD", -1, 1),
            Among("\u03BF\u03C5\u03B4\u03B5\u03C3", -1, 1)
        )
        val a_29 = arrayOf(
            Among("\u03C4\u03C1\u03B1\u03B3", -1, 1),
            Among("\u03C6\u03B5", -1, 1),
            Among("\u03BA\u03B1\u03BB\u03B9\u03B1\u03BA", -1, 1),
            Among("\u03B1\u03C1\u03BA", -1, 1),
            Among("\u03C3\u03BA", -1, 1),
            Among("\u03C0\u03B5\u03C4\u03B1\u03BB", -1, 1),
            Among("\u03B2\u03B5\u03BB", -1, 1),
            Among("\u03BB\u03BF\u03C5\u03BB", -1, 1),
            Among("\u03C6\u03BB", -1, 1),
            Among("\u03C7\u03BD", -1, 1),
            Among("\u03C0\u03BB\u03B5\u03BE", -1, 1),
            Among("\u03C3\u03C0", -1, 1),
            Among("\u03C6\u03C1", -1, 1),
            Among("\u03C3", -1, 1),
            Among("\u03BB\u03B9\u03C7", -1, 1)
        )
        val a_30 = arrayOf(
            Among("\u03B5\u03C9\u03BD", -1, 1),
            Among("\u03B5\u03C9\u03C3", -1, 1)
        )
        val a_31 = arrayOf(
            Among("\u03B4", -1, 1),
            Among("\u03B9\u03B4", 0, 1),
            Among("\u03B8", -1, 1),
            Among("\u03B3\u03B1\u03BB", -1, 1),
            Among("\u03B5\u03BB", -1, 1),
            Among("\u03BD", -1, 1),
            Among("\u03C0", -1, 1),
            Among("\u03C0\u03B1\u03C1", -1, 1)
        )
        val a_32 = arrayOf(
            Among("\u03B9\u03B1", -1, 1),
            Among("\u03B9\u03C9\u03BD", -1, 1),
            Among("\u03B9\u03BF\u03C5", -1, 1)
        )
        val a_33 = arrayOf(
            Among("\u03B9\u03BA\u03B1", -1, 1),
            Among("\u03B9\u03BA\u03C9\u03BD", -1, 1),
            Among("\u03B9\u03BA\u03BF", -1, 1),
            Among("\u03B9\u03BA\u03BF\u03C5", -1, 1)
        )
        val a_34 = arrayOf(
            Among("\u03B1\u03B4", -1, 1),
            Among("\u03C3\u03C5\u03BD\u03B1\u03B4", 0, 1),
            Among("\u03BA\u03B1\u03C4\u03B1\u03B4", 0, 1),
            Among("\u03B1\u03BD\u03C4\u03B9\u03B4", -1, 1),
            Among("\u03B5\u03BD\u03B4", -1, 1),
            Among("\u03C6\u03C5\u03BB\u03BF\u03B4", -1, 1),
            Among("\u03C5\u03C0\u03BF\u03B4", -1, 1),
            Among("\u03C0\u03C1\u03C9\u03C4\u03BF\u03B4", -1, 1),
            Among("\u03B5\u03BE\u03C9\u03B4", -1, 1),
            Among("\u03B7\u03B8", -1, 1),
            Among("\u03B1\u03BD\u03B7\u03B8", 9, 1),
            Among("\u03BE\u03B9\u03BA", -1, 1),
            Among("\u03B1\u03BB", -1, 1),
            Among("\u03B1\u03BC\u03BC\u03BF\u03C7\u03B1\u03BB", 12, 1),
            Among("\u03C3\u03C5\u03BD\u03BF\u03BC\u03B7\u03BB", -1, 1),
            Among("\u03BC\u03C0\u03BF\u03BB", -1, 1),
            Among("\u03BC\u03BF\u03C5\u03BB", -1, 1),
            Among("\u03C4\u03C3\u03B1\u03BC", -1, 1),
            Among("\u03B2\u03C1\u03C9\u03BC", -1, 1),
            Among("\u03B1\u03BC\u03B1\u03BD", -1, 1),
            Among("\u03BC\u03C0\u03B1\u03BD", -1, 1),
            Among("\u03BA\u03B1\u03BB\u03BB\u03B9\u03BD", -1, 1),
            Among("\u03C0\u03BF\u03C3\u03C4\u03B5\u03BB\u03BD", -1, 1),
            Among("\u03C6\u03B9\u03BB\u03BF\u03BD", -1, 1),
            Among("\u03BA\u03B1\u03BB\u03C0", -1, 1),
            Among("\u03B3\u03B5\u03C1", -1, 1),
            Among("\u03C7\u03B1\u03C3", -1, 1),
            Among("\u03BC\u03C0\u03BF\u03C3", -1, 1),
            Among("\u03C0\u03BB\u03B9\u03B1\u03C4\u03C3", -1, 1),
            Among("\u03C0\u03B5\u03C4\u03C3", -1, 1),
            Among("\u03C0\u03B9\u03C4\u03C3", -1, 1),
            Among("\u03C6\u03C5\u03C3", -1, 1),
            Among("\u03BC\u03C0\u03B1\u03B3\u03B9\u03B1\u03C4", -1, 1),
            Among("\u03BD\u03B9\u03C4", -1, 1),
            Among("\u03C0\u03B9\u03BA\u03B1\u03BD\u03C4", -1, 1),
            Among("\u03C3\u03B5\u03C1\u03C4", -1, 1)
        )
        val a_35 = arrayOf(
            Among("\u03B1\u03B3\u03B1\u03BC\u03B5", -1, 1),
            Among("\u03B7\u03BA\u03B1\u03BC\u03B5", -1, 1),
            Among("\u03B7\u03B8\u03B7\u03BA\u03B1\u03BC\u03B5", 1, 1),
            Among("\u03B7\u03C3\u03B1\u03BC\u03B5", -1, 1),
            Among("\u03BF\u03C5\u03C3\u03B1\u03BC\u03B5", -1, 1)
        )
        val a_36 = arrayOf(
            Among("\u03B2\u03BF\u03C5\u03B2", -1, 1),
            Among("\u03BE\u03B5\u03B8", -1, 1),
            Among("\u03C0\u03B5\u03B8", -1, 1),
            Among("\u03B1\u03C0\u03BF\u03B8", -1, 1),
            Among("\u03B1\u03C0\u03BF\u03BA", -1, 1),
            Among("\u03BF\u03C5\u03BB", -1, 1),
            Among("\u03B1\u03BD\u03B1\u03C0", -1, 1),
            Among("\u03C0\u03B9\u03BA\u03C1", -1, 1),
            Among("\u03C0\u03BF\u03C4", -1, 1),
            Among("\u03B1\u03C0\u03BF\u03C3\u03C4", -1, 1),
            Among("\u03C7", -1, 1),
            Among("\u03C3\u03B9\u03C7", 10, 1)
        )
        val a_37 = arrayOf(
            Among("\u03C4\u03C1", -1, 1),
            Among("\u03C4\u03C3", -1, 1)
        )
        val a_38 = arrayOf(
            Among("\u03B1\u03B3\u03B1\u03BD\u03B5", -1, 1),
            Among("\u03B7\u03BA\u03B1\u03BD\u03B5", -1, 1),
            Among("\u03B7\u03B8\u03B7\u03BA\u03B1\u03BD\u03B5", 1, 1),
            Among("\u03B7\u03C3\u03B1\u03BD\u03B5", -1, 1),
            Among("\u03BF\u03C5\u03C3\u03B1\u03BD\u03B5", -1, 1),
            Among("\u03BF\u03BD\u03C4\u03B1\u03BD\u03B5", -1, 1),
            Among("\u03B9\u03BF\u03BD\u03C4\u03B1\u03BD\u03B5", 5, 1),
            Among("\u03BF\u03C5\u03BD\u03C4\u03B1\u03BD\u03B5", -1, 1),
            Among("\u03B9\u03BF\u03C5\u03BD\u03C4\u03B1\u03BD\u03B5", 7, 1),
            Among("\u03BF\u03C4\u03B1\u03BD\u03B5", -1, 1),
            Among("\u03B9\u03BF\u03C4\u03B1\u03BD\u03B5", 9, 1)
        )
        val a_39 = arrayOf(
            Among("\u03C4\u03B1\u03B2", -1, 1),
            Among("\u03BD\u03C4\u03B1\u03B2", 0, 1),
            Among("\u03C8\u03B7\u03BB\u03BF\u03C4\u03B1\u03B2", 0, 1),
            Among("\u03BB\u03B9\u03B2", -1, 1),
            Among("\u03BA\u03BB\u03B9\u03B2", 3, 1),
            Among("\u03BE\u03B7\u03C1\u03BF\u03BA\u03BB\u03B9\u03B2", 4, 1),
            Among("\u03B3", -1, 1),
            Among("\u03B1\u03B3", 6, 1),
            Among("\u03C4\u03C1\u03B1\u03B3", 7, 1),
            Among("\u03C4\u03C3\u03B1\u03B3", 7, 1),
            Among("\u03B1\u03B8\u03B9\u03B3\u03B3", 6, 1),
            Among("\u03C4\u03C3\u03B9\u03B3\u03B3", 6, 1),
            Among("\u03B1\u03C4\u03C3\u03B9\u03B3\u03B3", 11, 1),
            Among("\u03C3\u03C4\u03B5\u03B3", 6, 1),
            Among("\u03B1\u03C0\u03B7\u03B3", 6, 1),
            Among("\u03C3\u03B9\u03B3", 6, 1),
            Among("\u03B1\u03BD\u03BF\u03C1\u03B3", 6, 1),
            Among("\u03B5\u03BD\u03BF\u03C1\u03B3", 6, 1),
            Among("\u03BA\u03B1\u03BB\u03C0\u03BF\u03C5\u03B6", -1, 1),
            Among("\u03B8", -1, 1),
            Among("\u03BC\u03C9\u03B1\u03BC\u03B5\u03B8", 19, 1),
            Among("\u03C0\u03B9\u03B8", 19, 1),
            Among("\u03B1\u03C0\u03B9\u03B8", 21, 1),
            Among("\u03B4\u03B5\u03BA", -1, 1),
            Among("\u03C0\u03B5\u03BB\u03B5\u03BA", -1, 1),
            Among("\u03B9\u03BA", -1, 1),
            Among("\u03B1\u03BD\u03B9\u03BA", 25, 1),
            Among("\u03B2\u03BF\u03C5\u03BB\u03BA", -1, 1),
            Among("\u03B2\u03B1\u03C3\u03BA", -1, 1),
            Among("\u03B2\u03C1\u03B1\u03C7\u03C5\u03BA", -1, 1),
            Among("\u03B3\u03B1\u03BB", -1, 1),
            Among("\u03BA\u03B1\u03C4\u03B1\u03B3\u03B1\u03BB", 30, 1),
            Among("\u03BF\u03BB\u03BF\u03B3\u03B1\u03BB", 30, 1),
            Among("\u03B2\u03B1\u03B8\u03C5\u03B3\u03B1\u03BB", 30, 1),
            Among("\u03BC\u03B5\u03BB", -1, 1),
            Among("\u03BA\u03B1\u03C3\u03C4\u03B5\u03BB", -1, 1),
            Among("\u03C0\u03BF\u03C1\u03C4\u03BF\u03BB", -1, 1),
            Among("\u03C0\u03BB", -1, 1),
            Among("\u03B4\u03B9\u03C0\u03BB", 37, 1),
            Among("\u03BB\u03B1\u03BF\u03C0\u03BB", 37, 1),
            Among("\u03C8\u03C5\u03C7\u03BF\u03C0\u03BB", 37, 1),
            Among("\u03BF\u03C5\u03BB", -1, 1),
            Among("\u03BC", -1, 1),
            Among("\u03BF\u03BB\u03B9\u03B3\u03BF\u03B4\u03B1\u03BC", 42, 1),
            Among("\u03BC\u03BF\u03C5\u03C3\u03BF\u03C5\u03BB\u03BC", 42, 1),
            Among("\u03B4\u03C1\u03B1\u03B4\u03BF\u03C5\u03BC", 42, 1),
            Among("\u03B2\u03C1\u03B1\u03C7\u03BC", 42, 1),
            Among("\u03BD", -1, 1),
            Among("\u03B1\u03BC\u03B5\u03C1\u03B9\u03BA\u03B1\u03BD", 47, 1),
            Among("\u03C0", -1, 1),
            Among("\u03B1\u03B4\u03B1\u03C0", 49, 1),
            Among("\u03C7\u03B1\u03BC\u03B7\u03BB\u03BF\u03B4\u03B1\u03C0", 49, 1),
            Among("\u03C0\u03BF\u03BB\u03C5\u03B4\u03B1\u03C0", 49, 1),
            Among("\u03BA\u03BF\u03C0", 49, 1),
            Among("\u03C5\u03C0\u03BF\u03BA\u03BF\u03C0", 53, 1),
            Among("\u03C4\u03C3\u03BF\u03C0", 49, 1),
            Among("\u03C3\u03C0", 49, 1),
            Among("\u03B5\u03C1", -1, 1),
            Among("\u03B3\u03B5\u03C1", 57, 1),
            Among("\u03B2\u03B5\u03C4\u03B5\u03C1", 57, 1),
            Among("\u03BB\u03BF\u03C5\u03B8\u03B7\u03C1", -1, 1),
            Among("\u03BA\u03BF\u03C1\u03BC\u03BF\u03C1", -1, 1),
            Among("\u03C0\u03B5\u03C1\u03B9\u03C4\u03C1", -1, 1),
            Among("\u03BF\u03C5\u03C1", -1, 1),
            Among("\u03C3", -1, 1),
            Among("\u03B2\u03B1\u03C3", 64, 1),
            Among("\u03C0\u03BF\u03BB\u03B9\u03C3", 64, 1),
            Among("\u03C3\u03B1\u03C1\u03B1\u03BA\u03B1\u03C4\u03C3", 64, 1),
            Among("\u03B8\u03C5\u03C3", 64, 1),
            Among("\u03B4\u03B9\u03B1\u03C4", -1, 1),
            Among("\u03C0\u03BB\u03B1\u03C4", -1, 1),
            Among("\u03C4\u03C3\u03B1\u03C1\u03BB\u03B1\u03C4", -1, 1),
            Among("\u03C4\u03B5\u03C4", -1, 1),
            Among("\u03C0\u03BF\u03C5\u03C1\u03B9\u03C4", -1, 1),
            Among("\u03C3\u03BF\u03C5\u03BB\u03C4", -1, 1),
            Among("\u03BC\u03B1\u03B9\u03BD\u03C4", -1, 1),
            Among("\u03B6\u03C9\u03BD\u03C4", -1, 1),
            Among("\u03BA\u03B1\u03C3\u03C4", -1, 1),
            Among("\u03C6", -1, 1),
            Among("\u03B4\u03B9\u03B1\u03C6", 78, 1),
            Among("\u03C3\u03C4\u03B5\u03C6", 78, 1),
            Among("\u03C6\u03C9\u03C4\u03BF\u03C3\u03C4\u03B5\u03C6", 80, 1),
            Among("\u03C0\u03B5\u03C1\u03B7\u03C6", 78, 1),
            Among("\u03C5\u03C0\u03B5\u03C1\u03B7\u03C6", 82, 1),
            Among("\u03BA\u03BF\u03B9\u03BB\u03B1\u03C1\u03C6", 78, 1),
            Among("\u03C0\u03B5\u03BD\u03C4\u03B1\u03C1\u03C6", 78, 1),
            Among("\u03BF\u03C1\u03C6", 78, 1),
            Among("\u03C7", -1, 1),
            Among("\u03B1\u03BC\u03B7\u03C7", 87, 1),
            Among("\u03B2\u03B9\u03BF\u03BC\u03B7\u03C7", 87, 1),
            Among("\u03BC\u03B5\u03B3\u03BB\u03BF\u03B2\u03B9\u03BF\u03BC\u03B7\u03C7", 89, 1),
            Among("\u03BA\u03B1\u03C0\u03BD\u03BF\u03B2\u03B9\u03BF\u03BC\u03B7\u03C7", 89, 1),
            Among("\u03BC\u03B9\u03BA\u03C1\u03BF\u03B2\u03B9\u03BF\u03BC\u03B7\u03C7", 89, 1),
            Among("\u03C0\u03BF\u03BB\u03C5\u03BC\u03B7\u03C7", 87, 1),
            Among("\u03BB\u03B9\u03C7", 87, 1)
        )
        val a_40 = arrayOf(
            Among("\u03B7\u03C3\u03B5\u03C4\u03B5", -1, 1)
        )
        val a_41 = arrayOf(
            Among("\u03B5\u03BD\u03B4", -1, 1),
            Among("\u03C3\u03C5\u03BD\u03B4", -1, 1),
            Among("\u03BF\u03B4", -1, 1),
            Among("\u03B4\u03B9\u03B1\u03B8", -1, 1),
            Among("\u03BA\u03B1\u03B8", -1, 1),
            Among("\u03C1\u03B1\u03B8", -1, 1),
            Among("\u03C4\u03B1\u03B8", -1, 1),
            Among("\u03C4\u03B9\u03B8", -1, 1),
            Among("\u03B5\u03BA\u03B8", -1, 1),
            Among("\u03B5\u03BD\u03B8", -1, 1),
            Among("\u03C3\u03C5\u03BD\u03B8", -1, 1),
            Among("\u03C1\u03BF\u03B8", -1, 1),
            Among("\u03C5\u03C0\u03B5\u03C1\u03B8", -1, 1),
            Among("\u03C3\u03B8", -1, 1),
            Among("\u03B5\u03C5\u03B8", -1, 1),
            Among("\u03B1\u03C1\u03BA", -1, 1),
            Among("\u03C9\u03C6\u03B5\u03BB", -1, 1),
            Among("\u03B2\u03BF\u03BB", -1, 1),
            Among("\u03B1\u03B9\u03BD", -1, 1),
            Among("\u03C0\u03BF\u03BD", -1, 1),
            Among("\u03C1\u03BF\u03BD", -1, 1),
            Among("\u03C3\u03C5\u03BD", -1, 1),
            Among("\u03B2\u03B1\u03C1", -1, 1),
            Among("\u03B2\u03C1", -1, 1),
            Among("\u03B1\u03B9\u03C1", -1, 1),
            Among("\u03C6\u03BF\u03C1", -1, 1),
            Among("\u03B5\u03C5\u03C1", -1, 1),
            Among("\u03C0\u03C5\u03C1", -1, 1),
            Among("\u03C7\u03C9\u03C1", -1, 1),
            Among("\u03BD\u03B5\u03C4", -1, 1),
            Among("\u03C3\u03C7", -1, 1)
        )
        val a_42 = arrayOf(
            Among("\u03C0\u03B1\u03B3", -1, 1),
            Among("\u03B4", -1, 1),
            Among("\u03B1\u03B4", 1, 1),
            Among("\u03B8", -1, 1),
            Among("\u03B1\u03B8", 3, 1),
            Among("\u03C4\u03BF\u03BA", -1, 1),
            Among("\u03C3\u03BA", -1, 1),
            Among("\u03C0\u03B1\u03C1\u03B1\u03BA\u03B1\u03BB", -1, 1),
            Among("\u03C3\u03BA\u03B5\u03BB", -1, 1),
            Among("\u03B1\u03C0\u03BB", -1, 1),
            Among("\u03B5\u03BC", -1, 1),
            Among("\u03B1\u03BD", -1, 1),
            Among("\u03B2\u03B5\u03BD", -1, 1),
            Among("\u03B2\u03B1\u03C1\u03BF\u03BD", -1, 1),
            Among("\u03BA\u03BF\u03C0", -1, 1),
            Among("\u03C3\u03B5\u03C1\u03C0", -1, 1),
            Among("\u03B1\u03B2\u03B1\u03C1", -1, 1),
            Among("\u03B5\u03BD\u03B1\u03C1", -1, 1),
            Among("\u03B1\u03B2\u03C1", -1, 1),
            Among("\u03BC\u03C0\u03BF\u03C1", -1, 1),
            Among("\u03B8\u03B1\u03C1\u03C1", -1, 1),
            Among("\u03BD\u03C4\u03C1", -1, 1),
            Among("\u03C5", -1, 1),
            Among("\u03BD\u03B9\u03C6", -1, 1),
            Among("\u03C3\u03C5\u03C1\u03C6", -1, 1)
        )
        val a_43 = arrayOf(
            Among("\u03BF\u03BD\u03C4\u03B1\u03C3", -1, 1),
            Among("\u03C9\u03BD\u03C4\u03B1\u03C3", -1, 1)
        )
        val a_44 = arrayOf(
            Among("\u03BF\u03BC\u03B1\u03C3\u03C4\u03B5", -1, 1),
            Among("\u03B9\u03BF\u03BC\u03B1\u03C3\u03C4\u03B5", 0, 1)
        )
        val a_45 = arrayOf(
            Among("\u03C0", -1, 1),
            Among("\u03B1\u03C0", 0, 1),
            Among("\u03B1\u03BA\u03B1\u03C4\u03B1\u03C0", 1, 1),
            Among("\u03C3\u03C5\u03BC\u03C0", 0, 1),
            Among("\u03B1\u03C3\u03C5\u03BC\u03C0", 3, 1),
            Among("\u03B1\u03BC\u03B5\u03C4\u03B1\u03BC\u03C6", -1, 1)
        )
        val a_46 = arrayOf(
            Among("\u03B6", -1, 1),
            Among("\u03B1\u03BB", -1, 1),
            Among("\u03C0\u03B1\u03C1\u03B1\u03BA\u03B1\u03BB", 1, 1),
            Among("\u03B5\u03BA\u03C4\u03B5\u03BB", -1, 1),
            Among("\u03BC", -1, 1),
            Among("\u03BE", -1, 1),
            Among("\u03C0\u03C1\u03BF", -1, 1),
            Among("\u03B1\u03C1", -1, 1),
            Among("\u03BD\u03B9\u03C3", -1, 1)
        )
        val a_47 = arrayOf(
            Among("\u03B7\u03B8\u03B7\u03BA\u03B1", -1, 1),
            Among("\u03B7\u03B8\u03B7\u03BA\u03B5", -1, 1),
            Among("\u03B7\u03B8\u03B7\u03BA\u03B5\u03C3", -1, 1)
        )
        val a_48 = arrayOf(
            Among("\u03C0\u03B9\u03B8", -1, 1),
            Among("\u03BF\u03B8", -1, 1),
            Among("\u03BD\u03B1\u03C1\u03B8", -1, 1),
            Among("\u03C3\u03BA\u03BF\u03C5\u03BB", -1, 1),
            Among("\u03C3\u03BA\u03C9\u03BB", -1, 1),
            Among("\u03C3\u03C6", -1, 1)
        )
        val a_49 = arrayOf(
            Among("\u03B8", -1, 1),
            Among("\u03B4\u03B9\u03B1\u03B8", 0, 1),
            Among("\u03C0\u03B1\u03C1\u03B1\u03BA\u03B1\u03C4\u03B1\u03B8", 0, 1),
            Among("\u03C3\u03C5\u03BD\u03B8", 0, 1),
            Among("\u03C0\u03C1\u03BF\u03C3\u03B8", 0, 1)
        )
        val a_50 = arrayOf(
            Among("\u03B7\u03BA\u03B1", -1, 1),
            Among("\u03B7\u03BA\u03B5", -1, 1),
            Among("\u03B7\u03BA\u03B5\u03C3", -1, 1)
        )
        val a_51 = arrayOf(
            Among("\u03C6\u03B1\u03B3", -1, 1),
            Among("\u03BB\u03B7\u03B3", -1, 1),
            Among("\u03C6\u03C1\u03C5\u03B4", -1, 1),
            Among("\u03BC\u03B1\u03BD\u03C4\u03B9\u03BB", -1, 1),
            Among("\u03BC\u03B1\u03BB\u03BB", -1, 1),
            Among("\u03BF\u03BC", -1, 1),
            Among("\u03B2\u03BB\u03B5\u03C0", -1, 1),
            Among("\u03C0\u03BF\u03B4\u03B1\u03C1", -1, 1),
            Among("\u03BA\u03C5\u03BC\u03B1\u03C4", -1, 1),
            Among("\u03C0\u03C1\u03C9\u03C4", -1, 1),
            Among("\u03BB\u03B1\u03C7", -1, 1),
            Among("\u03C0\u03B1\u03BD\u03C4\u03B1\u03C7", -1, 1)
        )
        val a_52 = arrayOf(
            Among("\u03C4\u03C3\u03B1", -1, 1),
            Among("\u03C7\u03B1\u03B4", -1, 1),
            Among("\u03BC\u03B5\u03B4", -1, 1),
            Among("\u03BB\u03B1\u03BC\u03C0\u03B9\u03B4", -1, 1),
            Among("\u03B4\u03B5", -1, 1),
            Among("\u03C0\u03BB\u03B5", -1, 1),
            Among("\u03BC\u03B5\u03C3\u03B1\u03B6", -1, 1),
            Among("\u03B4\u03B5\u03C3\u03C0\u03BF\u03B6", -1, 1),
            Among("\u03B1\u03B9\u03B8", -1, 1),
            Among("\u03C6\u03B1\u03C1\u03BC\u03B1\u03BA", -1, 1),
            Among("\u03B1\u03B3\u03BA", -1, 1),
            Among("\u03B1\u03BD\u03B7\u03BA", -1, 1),
            Among("\u03BB", -1, 1),
            Among("\u03BC", -1, 1),
            Among("\u03B1\u03BC", 13, 1),
            Among("\u03B2\u03C1\u03BF\u03BC", 13, 1),
            Among("\u03C5\u03C0\u03BF\u03C4\u03B5\u03B9\u03BD", -1, 1),
            Among("\u03B5\u03BA\u03BB\u03B9\u03C0", -1, 1),
            Among("\u03C1", -1, 1),
            Among("\u03B5\u03BD\u03B4\u03B9\u03B1\u03C6\u03B5\u03C1", 18, 1),
            Among("\u03B1\u03BD\u03B1\u03C1\u03C1", 18, 1),
            Among("\u03C0\u03B1\u03C4", -1, 1),
            Among("\u03BA\u03B1\u03B8\u03B1\u03C1\u03B5\u03C5", -1, 1),
            Among("\u03B4\u03B5\u03C5\u03C4\u03B5\u03C1\u03B5\u03C5", -1, 1),
            Among("\u03BB\u03B5\u03C7", -1, 1)
        )
        val a_53 = arrayOf(
            Among("\u03BF\u03C5\u03C3\u03B1", -1, 1),
            Among("\u03BF\u03C5\u03C3\u03B5", -1, 1),
            Among("\u03BF\u03C5\u03C3\u03B5\u03C3", -1, 1)
        )
        val a_54 = arrayOf(
            Among("\u03C0\u03B5\u03BB", -1, 1),
            Among("\u03BB\u03BB", -1, 1),
            Among("\u03C3\u03BC\u03B7\u03BD", -1, 1),
            Among("\u03C1\u03C0", -1, 1),
            Among("\u03C0\u03C1", -1, 1),
            Among("\u03C6\u03C1", -1, 1),
            Among("\u03C7\u03BF\u03C1\u03C4", -1, 1),
            Among("\u03BF\u03C6", -1, 1),
            Among("\u03C8\u03BF\u03C6", 7, -1),
            Among("\u03C3\u03C6", -1, 1),
            Among("\u03BB\u03BF\u03C7", -1, 1),
            Among("\u03BD\u03B1\u03C5\u03BB\u03BF\u03C7", 10, -1)
        )
        val a_55 = arrayOf(
            Among("\u03B1\u03BC\u03B1\u03BB\u03BB\u03B9", -1, 1),
            Among("\u03BB", -1, 1),
            Among("\u03B1\u03BC\u03B1\u03BB", 1, 1),
            Among("\u03BC", -1, 1),
            Among("\u03BF\u03C5\u03BB\u03B1\u03BC", 3, 1),
            Among("\u03B5\u03BD", -1, 1),
            Among("\u03B4\u03B5\u03C1\u03B2\u03B5\u03BD", 5, 1),
            Among("\u03C0", -1, 1),
            Among("\u03B1\u03B5\u03B9\u03C0", 7, 1),
            Among("\u03B1\u03C1\u03C4\u03B9\u03C0", 7, 1),
            Among("\u03C3\u03C5\u03BC\u03C0", 7, 1),
            Among("\u03BD\u03B5\u03BF\u03C0", 7, 1),
            Among("\u03BA\u03C1\u03BF\u03BA\u03B1\u03BB\u03BF\u03C0", 7, 1),
            Among("\u03BF\u03BB\u03BF\u03C0", 7, 1),
            Among("\u03C0\u03C1\u03BF\u03C3\u03C9\u03C0\u03BF\u03C0", 7, 1),
            Among("\u03C3\u03B9\u03B4\u03B7\u03C1\u03BF\u03C0", 7, 1),
            Among("\u03B4\u03C1\u03BF\u03C3\u03BF\u03C0", 7, 1),
            Among("\u03B1\u03C3\u03C0", 7, 1),
            Among("\u03B1\u03BD\u03C5\u03C0", 7, 1),
            Among("\u03C1", -1, 1),
            Among("\u03B1\u03C3\u03C0\u03B1\u03C1", 19, 1),
            Among("\u03C7\u03B1\u03C1", 19, 1),
            Among("\u03B1\u03C7\u03B1\u03C1", 21, 1),
            Among("\u03B1\u03C0\u03B5\u03C1", 19, 1),
            Among("\u03C4\u03C1", 19, 1),
            Among("\u03BF\u03C5\u03C1", 19, 1),
            Among("\u03C4", -1, 1),
            Among("\u03B4\u03B9\u03B1\u03C4", 26, 1),
            Among("\u03B5\u03C0\u03B9\u03C4", 26, 1),
            Among("\u03C3\u03C5\u03BD\u03C4", 26, 1),
            Among("\u03BF\u03BC\u03BF\u03C4", 26, 1),
            Among("\u03BD\u03BF\u03BC\u03BF\u03C4", 30, 1),
            Among("\u03B1\u03C0\u03BF\u03C4", 26, 1),
            Among("\u03C5\u03C0\u03BF\u03C4", 26, 1),
            Among("\u03B1\u03B2\u03B1\u03C3\u03C4", 26, 1),
            Among("\u03B1\u03B9\u03BC\u03BF\u03C3\u03C4", 26, 1),
            Among("\u03C0\u03C1\u03BF\u03C3\u03C4", 26, 1),
            Among("\u03B1\u03BD\u03C5\u03C3\u03C4", 26, 1),
            Among("\u03BD\u03B1\u03C5", -1, 1),
            Among("\u03B1\u03C6", -1, 1),
            Among("\u03BE\u03B5\u03C6", -1, 1),
            Among("\u03B1\u03B4\u03B7\u03C6", -1, 1),
            Among("\u03C0\u03B1\u03BC\u03C6", -1, 1),
            Among("\u03C0\u03BF\u03BB\u03C5\u03C6", -1, 1)
        )
        val a_56 = arrayOf(
            Among("\u03B1\u03B3\u03B1", -1, 1),
            Among("\u03B1\u03B3\u03B5", -1, 1),
            Among("\u03B1\u03B3\u03B5\u03C3", -1, 1)
        )
        val a_57 = arrayOf(
            Among("\u03B7\u03C3\u03B1", -1, 1),
            Among("\u03B7\u03C3\u03B5", -1, 1),
            Among("\u03B7\u03C3\u03BF\u03C5", -1, 1)
        )
        val a_58 = arrayOf(
            Among("\u03BD", -1, 1),
            Among("\u03B4\u03C9\u03B4\u03B5\u03BA\u03B1\u03BD", 0, 1),
            Among("\u03B5\u03C0\u03C4\u03B1\u03BD", 0, 1),
            Among("\u03BC\u03B5\u03B3\u03B1\u03BB\u03BF\u03BD", 0, 1),
            Among("\u03B5\u03C1\u03B7\u03BC\u03BF\u03BD", 0, 1),
            Among("\u03C7\u03B5\u03C1\u03C3\u03BF\u03BD", 0, 1)
        )
        val a_59 = arrayOf(
            Among("\u03B7\u03C3\u03C4\u03B5", -1, 1)
        )
        val a_60 = arrayOf(
            Among("\u03C3\u03B2", -1, 1),
            Among("\u03B1\u03C3\u03B2", 0, 1),
            Among("\u03B1\u03C0\u03BB", -1, 1),
            Among("\u03B1\u03B5\u03B9\u03BC\u03BD", -1, 1),
            Among("\u03C7\u03C1", -1, 1),
            Among("\u03B1\u03C7\u03C1", 4, 1),
            Among("\u03BA\u03BF\u03B9\u03BD\u03BF\u03C7\u03C1", 4, 1),
            Among("\u03B4\u03C5\u03C3\u03C7\u03C1", 4, 1),
            Among("\u03B5\u03C5\u03C7\u03C1", 4, 1),
            Among("\u03C0\u03B1\u03BB\u03B9\u03BC\u03C8", -1, 1)
        )
        val a_61 = arrayOf(
            Among("\u03BF\u03C5\u03BD\u03B5", -1, 1),
            Among("\u03B7\u03B8\u03BF\u03C5\u03BD\u03B5", 0, 1),
            Among("\u03B7\u03C3\u03BF\u03C5\u03BD\u03B5", 0, 1)
        )
        val a_62 = arrayOf(
            Among("\u03C3\u03C0\u03B9", -1, 1),
            Among("\u03BD", -1, 1),
            Among("\u03B5\u03BE\u03C9\u03BD", 1, 1),
            Among("\u03C1", -1, 1),
            Among("\u03C3\u03C4\u03C1\u03B1\u03B2\u03BF\u03BC\u03BF\u03C5\u03C4\u03C3", -1, 1),
            Among("\u03BA\u03B1\u03BA\u03BF\u03BC\u03BF\u03C5\u03C4\u03C3", -1, 1)
        )
        val a_63 = arrayOf(
            Among("\u03BF\u03C5\u03BC\u03B5", -1, 1),
            Among("\u03B7\u03B8\u03BF\u03C5\u03BC\u03B5", 0, 1),
            Among("\u03B7\u03C3\u03BF\u03C5\u03BC\u03B5", 0, 1)
        )
        val a_64 = arrayOf(
            Among("\u03B1\u03B6", -1, 1),
            Among("\u03C9\u03C1\u03B9\u03BF\u03C0\u03BB", -1, 1),
            Among("\u03B1\u03C3\u03BF\u03C5\u03C3", -1, 1),
            Among("\u03C0\u03B1\u03C1\u03B1\u03C3\u03BF\u03C5\u03C3", 2, 1),
            Among("\u03B1\u03BB\u03BB\u03BF\u03C3\u03BF\u03C5\u03C3", -1, 1),
            Among("\u03C6", -1, 1),
            Among("\u03C7", -1, 1)
        )
        val a_65 = arrayOf(
            Among("\u03BC\u03B1\u03C4\u03B1", -1, 1),
            Among("\u03BC\u03B1\u03C4\u03C9\u03BD", -1, 1),
            Among("\u03BC\u03B1\u03C4\u03BF\u03C3", -1, 1)
        )
        val a_66 = arrayOf(
            Among("\u03B1", -1, 1),
            Among("\u03B9\u03BF\u03C5\u03BC\u03B1", 0, 1),
            Among("\u03BF\u03BC\u03BF\u03C5\u03BD\u03B1", 0, 1),
            Among("\u03B9\u03BF\u03BC\u03BF\u03C5\u03BD\u03B1", 2, 1),
            Among("\u03BF\u03C3\u03BF\u03C5\u03BD\u03B1", 0, 1),
            Among("\u03B9\u03BF\u03C3\u03BF\u03C5\u03BD\u03B1", 4, 1),
            Among("\u03B5", -1, 1),
            Among("\u03B1\u03B3\u03B1\u03C4\u03B5", 6, 1),
            Among("\u03B7\u03BA\u03B1\u03C4\u03B5", 6, 1),
            Among("\u03B7\u03B8\u03B7\u03BA\u03B1\u03C4\u03B5", 8, 1),
            Among("\u03B7\u03C3\u03B1\u03C4\u03B5", 6, 1),
            Among("\u03BF\u03C5\u03C3\u03B1\u03C4\u03B5", 6, 1),
            Among("\u03B5\u03B9\u03C4\u03B5", 6, 1),
            Among("\u03B7\u03B8\u03B5\u03B9\u03C4\u03B5", 12, 1),
            Among("\u03B9\u03B5\u03BC\u03B1\u03C3\u03C4\u03B5", 6, 1),
            Among("\u03BF\u03C5\u03BC\u03B1\u03C3\u03C4\u03B5", 6, 1),
            Among("\u03B9\u03BF\u03C5\u03BC\u03B1\u03C3\u03C4\u03B5", 15, 1),
            Among("\u03B9\u03B5\u03C3\u03B1\u03C3\u03C4\u03B5", 6, 1),
            Among("\u03BF\u03C3\u03B1\u03C3\u03C4\u03B5", 6, 1),
            Among("\u03B9\u03BF\u03C3\u03B1\u03C3\u03C4\u03B5", 18, 1),
            Among("\u03B7", -1, 1),
            Among("\u03B9", -1, 1),
            Among("\u03B1\u03BC\u03B1\u03B9", 21, 1),
            Among("\u03B9\u03B5\u03BC\u03B1\u03B9", 21, 1),
            Among("\u03BF\u03BC\u03B1\u03B9", 21, 1),
            Among("\u03BF\u03C5\u03BC\u03B1\u03B9", 21, 1),
            Among("\u03B1\u03C3\u03B1\u03B9", 21, 1),
            Among("\u03B5\u03C3\u03B1\u03B9", 21, 1),
            Among("\u03B9\u03B5\u03C3\u03B1\u03B9", 27, 1),
            Among("\u03B1\u03C4\u03B1\u03B9", 21, 1),
            Among("\u03B5\u03C4\u03B1\u03B9", 21, 1),
            Among("\u03B9\u03B5\u03C4\u03B1\u03B9", 30, 1),
            Among("\u03BF\u03BD\u03C4\u03B1\u03B9", 21, 1),
            Among("\u03BF\u03C5\u03BD\u03C4\u03B1\u03B9", 21, 1),
            Among("\u03B9\u03BF\u03C5\u03BD\u03C4\u03B1\u03B9", 33, 1),
            Among("\u03B5\u03B9", 21, 1),
            Among("\u03B1\u03B5\u03B9", 35, 1),
            Among("\u03B7\u03B8\u03B5\u03B9", 35, 1),
            Among("\u03B7\u03C3\u03B5\u03B9", 35, 1),
            Among("\u03BF\u03B9", 21, 1),
            Among("\u03B1\u03BD", -1, 1),
            Among("\u03B1\u03B3\u03B1\u03BD", 40, 1),
            Among("\u03B7\u03BA\u03B1\u03BD", 40, 1),
            Among("\u03B7\u03B8\u03B7\u03BA\u03B1\u03BD", 42, 1),
            Among("\u03B7\u03C3\u03B1\u03BD", 40, 1),
            Among("\u03BF\u03C5\u03C3\u03B1\u03BD", 40, 1),
            Among("\u03BF\u03BD\u03C4\u03BF\u03C5\u03C3\u03B1\u03BD", 45, 1),
            Among("\u03B9\u03BF\u03BD\u03C4\u03BF\u03C5\u03C3\u03B1\u03BD", 46, 1),
            Among("\u03BF\u03BD\u03C4\u03B1\u03BD", 40, 1),
            Among("\u03B9\u03BF\u03BD\u03C4\u03B1\u03BD", 48, 1),
            Among("\u03BF\u03C5\u03BD\u03C4\u03B1\u03BD", 40, 1),
            Among("\u03B9\u03BF\u03C5\u03BD\u03C4\u03B1\u03BD", 50, 1),
            Among("\u03BF\u03C4\u03B1\u03BD", 40, 1),
            Among("\u03B9\u03BF\u03C4\u03B1\u03BD", 52, 1),
            Among("\u03BF\u03BC\u03B1\u03C3\u03C4\u03B1\u03BD", 40, 1),
            Among("\u03B9\u03BF\u03BC\u03B1\u03C3\u03C4\u03B1\u03BD", 54, 1),
            Among("\u03BF\u03C3\u03B1\u03C3\u03C4\u03B1\u03BD", 40, 1),
            Among("\u03B9\u03BF\u03C3\u03B1\u03C3\u03C4\u03B1\u03BD", 56, 1),
            Among("\u03BF\u03C5\u03BD", -1, 1),
            Among("\u03B7\u03B8\u03BF\u03C5\u03BD", 58, 1),
            Among("\u03BF\u03BC\u03BF\u03C5\u03BD", 58, 1),
            Among("\u03B9\u03BF\u03BC\u03BF\u03C5\u03BD", 60, 1),
            Among("\u03B7\u03C3\u03BF\u03C5\u03BD", 58, 1),
            Among("\u03BF\u03C3\u03BF\u03C5\u03BD", 58, 1),
            Among("\u03B9\u03BF\u03C3\u03BF\u03C5\u03BD", 63, 1),
            Among("\u03C9\u03BD", -1, 1),
            Among("\u03B7\u03B4\u03C9\u03BD", 65, 1),
            Among("\u03BF", -1, 1),
            Among("\u03B1\u03C3", -1, 1),
            Among("\u03B5\u03C3", -1, 1),
            Among("\u03B7\u03B4\u03B5\u03C3", 69, 1),
            Among("\u03B7\u03C3\u03B5\u03C3", 69, 1),
            Among("\u03B7\u03C3", -1, 1),
            Among("\u03B5\u03B9\u03C3", -1, 1),
            Among("\u03B7\u03B8\u03B5\u03B9\u03C3", 73, 1),
            Among("\u03BF\u03C3", -1, 1),
            Among("\u03C5\u03C3", -1, 1),
            Among("\u03BF\u03C5\u03C3", 76, 1),
            Among("\u03C5", -1, 1),
            Among("\u03BF\u03C5", 78, 1),
            Among("\u03C9", -1, 1),
            Among("\u03B1\u03C9", 80, 1),
            Among("\u03B7\u03B8\u03C9", 80, 1),
            Among("\u03B7\u03C3\u03C9", 80, 1)
        )
        val a_67 = arrayOf(
            Among("\u03BF\u03C4\u03B5\u03C1", -1, 1),
            Among("\u03B5\u03C3\u03C4\u03B5\u03C1", -1, 1),
            Among("\u03C5\u03C4\u03B5\u03C1", -1, 1),
            Among("\u03C9\u03C4\u03B5\u03C1", -1, 1),
            Among("\u03BF\u03C4\u03B1\u03C4", -1, 1),
            Among("\u03B5\u03C3\u03C4\u03B1\u03C4", -1, 1),
            Among("\u03C5\u03C4\u03B1\u03C4", -1, 1),
            Among("\u03C9\u03C4\u03B1\u03C4", -1, 1)
        )
        val g_v = charArrayOf(Char(81), Char(65), Char(16), Char(1))
        val g_v2 = charArrayOf(Char(81), Char(65), Char(0), Char(1))
    }

    private var B_test1: Boolean = false

    private fun r_has_min_length(): Boolean {
        return length >= 3
    }

    private fun r_tolower(): Boolean {
        var among_var: Int = 0
        wloop1@ while (true) {
            var v_1 = limit - cursor
            lab0@ do {
                ket = cursor
                among_var = findAmongB(a_0)
                bra = cursor
                when (among_var) {
                    1 -> {
                        sliceFrom("\u03B1")
                    }
                    2 -> {
                        sliceFrom("\u03B2")
                    }
                    3 -> {
                        sliceFrom("\u03B3")
                    }
                    4 -> {
                        sliceFrom("\u03B4")
                    }
                    5 -> {
                        sliceFrom("\u03B5")
                    }
                    6 -> {
                        sliceFrom("\u03B6")
                    }
                    7 -> {
                        sliceFrom("\u03B7")
                    }
                    8 -> {
                        sliceFrom("\u03B8")
                    }
                    9 -> {
                        sliceFrom("\u03B9")
                    }
                    10 -> {
                        sliceFrom("\u03BA")
                    }
                    11 -> {
                        sliceFrom("\u03BB")
                    }
                    12 -> {
                        sliceFrom("\u03BC")
                    }
                    13 -> {
                        sliceFrom("\u03BD")
                    }
                    14 -> {
                        sliceFrom("\u03BE")
                    }
                    15 -> {
                        sliceFrom("\u03BF")
                    }
                    16 -> {
                        sliceFrom("\u03C0")
                    }
                    17 -> {
                        sliceFrom("\u03C1")
                    }
                    18 -> {
                        sliceFrom("\u03C3")
                    }
                    19 -> {
                        sliceFrom("\u03C4")
                    }
                    20 -> {
                        sliceFrom("\u03C5")
                    }
                    21 -> {
                        sliceFrom("\u03C6")
                    }
                    22 -> {
                        sliceFrom("\u03C7")
                    }
                    23 -> {
                        sliceFrom("\u03C8")
                    }
                    24 -> {
                        sliceFrom("\u03C9")
                    }
                    25 -> {
                        if (cursor <= limitBackward) {
                            break@lab0
                        }
                        cursor--
                    }
                }
                continue@wloop1
            } while (false)
            cursor = limit - v_1
            break@wloop1
        }
        return true
    }

    private fun r_step1(): Boolean {
        var among_var: Int = 0
        ket = cursor
        among_var = findAmongB(a_1)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> {
                sliceFrom("\u03C6\u03B1")
            }
            2 -> {
                sliceFrom("\u03C3\u03BA\u03B1")
            }
            3 -> {
                sliceFrom("\u03BF\u03BB\u03BF")
            }
            4 -> {
                sliceFrom("\u03C3\u03BF")
            }
            5 -> {
                sliceFrom("\u03C4\u03B1\u03C4\u03BF")
            }
            6 -> {
                sliceFrom("\u03BA\u03C1\u03B5")
            }
            7 -> {
                sliceFrom("\u03C0\u03B5\u03C1")
            }
            8 -> {
                sliceFrom("\u03C4\u03B5\u03C1")
            }
            9 -> {
                sliceFrom("\u03C6\u03C9")
            }
            10 -> {
                sliceFrom("\u03BA\u03B1\u03B8\u03B5\u03C3\u03C4")
            }
            11 -> {
                sliceFrom("\u03B3\u03B5\u03B3\u03BF\u03BD")
            }
        }
        B_test1 = false
        return true
    }

    private fun r_steps1(): Boolean {
        var among_var: Int = 0
        ket = cursor
        if (findAmongB(a_3) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        ket = cursor
        bra = cursor
        among_var = findAmongB(a_2)
        if (among_var == 0) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        when (among_var) {
            1 -> {
                sliceFrom("\u03B9")
            }
            2 -> {
                sliceFrom("\u03B9\u03B6")
            }
        }
        return true
    }

    private fun r_steps2(): Boolean {
        ket = cursor
        if (findAmongB(a_5) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        ket = cursor
        bra = cursor
        if (findAmongB(a_4) == 0) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        sliceFrom("\u03C9\u03BD")
        return true
    }

    private fun r_steps3(): Boolean {
        var among_var: Int = 0
        ket = cursor
        if (findAmongB(a_7) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                if (!(eqSB("\u03B9\u03C3\u03B1"))) {
                    break@lab1
                }
                if (cursor > limitBackward) {
                    break@lab1
                }
                sliceFrom("\u03B9\u03C3")
                break@lab0
            } while (false)
            cursor = limit - v_1
            ket = cursor
            bra = cursor
            among_var = findAmongB(a_6)
            if (among_var == 0) {
                return false
            }
            if (cursor > limitBackward) {
                return false
            }
            when (among_var) {
                1 -> {
                    sliceFrom("\u03B9")
                }
                2 -> {
                    sliceFrom("\u03B9\u03C3")
                }
            }
        } while (false)
        return true
    }

    private fun r_steps4(): Boolean {
        ket = cursor
        if (findAmongB(a_9) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        ket = cursor
        bra = cursor
        if (findAmongB(a_8) == 0) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        sliceFrom("\u03B9")
        return true
    }

    private fun r_steps5(): Boolean {
        var among_var: Int = 0
        ket = cursor
        if (findAmongB(a_11) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        ket = cursor
        bra = cursor
        among_var = findAmongB(a_10)
        if (among_var == 0) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        when (among_var) {
            1 -> {
                sliceFrom("\u03B9")
            }
            2 -> {
                sliceFrom("\u03B9\u03C3\u03C4")
            }
        }
        return true
    }

    private fun r_steps6(): Boolean {
        var among_var: Int = 0
        ket = cursor
        if (findAmongB(a_14) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                ket = cursor
                bra = cursor
                among_var = findAmongB(a_12)
                if (among_var == 0) {
                    break@lab1
                }
                if (cursor > limitBackward) {
                    break@lab1
                }
                when (among_var) {
                    1 -> {
                        sliceFrom("\u03B9\u03C3\u03BC")
                    }
                    2 -> {
                        sliceFrom("\u03B9")
                    }
                }
                break@lab0
            } while (false)
            cursor = limit - v_1
            ket = cursor
            among_var = findAmongB(a_13)
            if (among_var == 0) {
                return false
            }
            bra = cursor
            when (among_var) {
                1 -> {
                    sliceFrom("\u03B1\u03B3\u03BD\u03C9\u03C3\u03C4")
                }
                2 -> {
                    sliceFrom("\u03B1\u03C4\u03BF\u03BC")
                }
                3 -> {
                    sliceFrom("\u03B3\u03BD\u03C9\u03C3\u03C4")
                }
                4 -> {
                    sliceFrom("\u03B5\u03B8\u03BD")
                }
                5 -> {
                    sliceFrom("\u03B5\u03BA\u03BB\u03B5\u03BA\u03C4")
                }
                6 -> {
                    sliceFrom("\u03C3\u03BA\u03B5\u03C0\u03C4")
                }
                7 -> {
                    sliceFrom("\u03C4\u03BF\u03C0")
                }
                8 -> {
                    sliceFrom("\u03B1\u03BB\u03B5\u03BE\u03B1\u03BD\u03B4\u03C1")
                }
                9 -> {
                    sliceFrom("\u03B2\u03C5\u03B6\u03B1\u03BD\u03C4")
                }
                10 -> {
                    sliceFrom("\u03B8\u03B5\u03B1\u03C4\u03C1")
                }
            }
        } while (false)
        return true
    }

    private fun r_steps7(): Boolean {
        ket = cursor
        if (findAmongB(a_16) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        ket = cursor
        bra = cursor
        if (findAmongB(a_15) == 0) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        sliceFrom("\u03B1\u03C1\u03B1\u03BA")
        return true
    }

    private fun r_steps8(): Boolean {
        var among_var: Int = 0
        ket = cursor
        if (findAmongB(a_18) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                ket = cursor
                bra = cursor
                among_var = findAmongB(a_17)
                if (among_var == 0) {
                    break@lab1
                }
                if (cursor > limitBackward) {
                    break@lab1
                }
                when (among_var) {
                    1 -> {
                        sliceFrom("\u03B1\u03BA")
                    }
                    2 -> {
                        sliceFrom("\u03B9\u03C4\u03C3")
                    }
                }
                break@lab0
            } while (false)
            cursor = limit - v_1
            ket = cursor
            bra = cursor
            if (!(eqSB("\u03BA\u03BF\u03C1"))) {
                return false
            }
            sliceFrom("\u03B9\u03C4\u03C3")
        } while (false)
        return true
    }

    private fun r_steps9(): Boolean {
        ket = cursor
        if (findAmongB(a_21) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                ket = cursor
                bra = cursor
                if (findAmongB(a_19) == 0) {
                    break@lab1
                }
                if (cursor > limitBackward) {
                    break@lab1
                }
                sliceFrom("\u03B9\u03B4")
                break@lab0
            } while (false)
            cursor = limit - v_1
            ket = cursor
            bra = cursor
            if (findAmongB(a_20) == 0) {
                return false
            }
            sliceFrom("\u03B9\u03B4")
        } while (false)
        return true
    }

    private fun r_steps10(): Boolean {
        ket = cursor
        if (findAmongB(a_23) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        ket = cursor
        bra = cursor
        if (findAmongB(a_22) == 0) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        sliceFrom("\u03B9\u03C3\u03BA")
        return true
    }

    private fun r_step2a(): Boolean {
        ket = cursor
        if (findAmongB(a_24) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        run {
            var v_1 = limit - cursor
            lab0@ do {
                if (findAmongB(a_25) == 0) {
                    break@lab0
                }
                return false
            } while (false)
            cursor = limit - v_1
        }
        run {
            var c = cursor
            insert(cursor, cursor, "\u03B1\u03B4")
            cursor = c
        }
        return true
    }

    private fun r_step2b(): Boolean {
        ket = cursor
        if (findAmongB(a_26) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        ket = cursor
        bra = cursor
        if (findAmongB(a_27) == 0) {
            return false
        }
        sliceFrom("\u03B5\u03B4")
        return true
    }

    private fun r_step2c(): Boolean {
        ket = cursor
        if (findAmongB(a_28) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        ket = cursor
        bra = cursor
        if (findAmongB(a_29) == 0) {
            return false
        }
        sliceFrom("\u03BF\u03C5\u03B4")
        return true
    }

    private fun r_step2d(): Boolean {
        ket = cursor
        if (findAmongB(a_30) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        ket = cursor
        bra = cursor
        if (findAmongB(a_31) == 0) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        sliceFrom("\u03B5")
        return true
    }

    private fun r_step3(): Boolean {
        ket = cursor
        if (findAmongB(a_32) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        ket = cursor
        bra = cursor
        if (!(inGroupingB(g_v, 945, 969))) {
            return false
        }
        sliceFrom("\u03B9")
        return true
    }

    private fun r_step4(): Boolean {
        ket = cursor
        if (findAmongB(a_33) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                ket = cursor
                bra = cursor
                if (!(inGroupingB(g_v, 945, 969))) {
                    break@lab1
                }
                sliceFrom("\u03B9\u03BA")
                break@lab0
            } while (false)
            cursor = limit - v_1
            ket = cursor
        } while (false)
        bra = cursor
        if (findAmongB(a_34) == 0) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        sliceFrom("\u03B9\u03BA")
        return true
    }

    private fun r_step5a(): Boolean {
        var v_1 = limit - cursor
        lab0@ do {
            if (!(eqSB("\u03B1\u03B3\u03B1\u03BC\u03B5"))) {
                break@lab0
            }
            if (cursor > limitBackward) {
                break@lab0
            }
            sliceFrom("\u03B1\u03B3\u03B1\u03BC")
        } while (false)
        cursor = limit - v_1
        var v_2 = limit - cursor
        lab1@ do {
            ket = cursor
            if (findAmongB(a_35) == 0) {
                break@lab1
            }
            bra = cursor
            sliceDel()
            B_test1 = false
        } while (false)
        cursor = limit - v_2
        ket = cursor
        if (!(eqSB("\u03B1\u03BC\u03B5"))) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        ket = cursor
        bra = cursor
        if (findAmongB(a_36) == 0) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        sliceFrom("\u03B1\u03BC")
        return true
    }

    private fun r_step5b(): Boolean {
        var v_1 = limit - cursor
        lab0@ do {
            ket = cursor
            if (findAmongB(a_38) == 0) {
                break@lab0
            }
            bra = cursor
            sliceDel()
            B_test1 = false
            ket = cursor
            bra = cursor
            if (findAmongB(a_37) == 0) {
                break@lab0
            }
            if (cursor > limitBackward) {
                break@lab0
            }
            sliceFrom("\u03B1\u03B3\u03B1\u03BD")
        } while (false)
        cursor = limit - v_1
        ket = cursor
        if (!(eqSB("\u03B1\u03BD\u03B5"))) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        lab1@ do {
            var v_2 = limit - cursor
            lab2@ do {
                ket = cursor
                bra = cursor
                if (!(inGroupingB(g_v2, 945, 969))) {
                    break@lab2
                }
                sliceFrom("\u03B1\u03BD")
                break@lab1
            } while (false)
            cursor = limit - v_2
            ket = cursor
        } while (false)
        bra = cursor
        if (findAmongB(a_39) == 0) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        sliceFrom("\u03B1\u03BD")
        return true
    }

    private fun r_step5c(): Boolean {
        var v_1 = limit - cursor
        lab0@ do {
            ket = cursor
            if (findAmongB(a_40) == 0) {
                break@lab0
            }
            bra = cursor
            sliceDel()
            B_test1 = false
        } while (false)
        cursor = limit - v_1
        ket = cursor
        if (!(eqSB("\u03B5\u03C4\u03B5"))) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        lab1@ do {
            var v_2 = limit - cursor
            lab2@ do {
                ket = cursor
                bra = cursor
                if (!(inGroupingB(g_v2, 945, 969))) {
                    break@lab2
                }
                sliceFrom("\u03B5\u03C4")
                break@lab1
            } while (false)
            cursor = limit - v_2
            lab3@ do {
                ket = cursor
                bra = cursor
                if (findAmongB(a_41) == 0) {
                    break@lab3
                }
                sliceFrom("\u03B5\u03C4")
                break@lab1
            } while (false)
            cursor = limit - v_2
            ket = cursor
        } while (false)
        bra = cursor
        if (findAmongB(a_42) == 0) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        sliceFrom("\u03B5\u03C4")
        return true
    }

    private fun r_step5d(): Boolean {
        ket = cursor
        if (findAmongB(a_43) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                ket = cursor
                bra = cursor
                if (!(eqSB("\u03B1\u03C1\u03C7"))) {
                    break@lab1
                }
                if (cursor > limitBackward) {
                    break@lab1
                }
                sliceFrom("\u03BF\u03BD\u03C4")
                break@lab0
            } while (false)
            cursor = limit - v_1
            ket = cursor
            bra = cursor
            if (!(eqSB("\u03BA\u03C1\u03B5"))) {
                return false
            }
            sliceFrom("\u03C9\u03BD\u03C4")
        } while (false)
        return true
    }

    private fun r_step5e(): Boolean {
        ket = cursor
        if (findAmongB(a_44) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        ket = cursor
        bra = cursor
        if (!(eqSB("\u03BF\u03BD"))) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        sliceFrom("\u03BF\u03BC\u03B1\u03C3\u03C4")
        return true
    }

    private fun r_step5f(): Boolean {
        var v_1 = limit - cursor
        lab0@ do {
            ket = cursor
            if (!(eqSB("\u03B9\u03B5\u03C3\u03C4\u03B5"))) {
                break@lab0
            }
            bra = cursor
            sliceDel()
            B_test1 = false
            ket = cursor
            bra = cursor
            if (findAmongB(a_45) == 0) {
                break@lab0
            }
            if (cursor > limitBackward) {
                break@lab0
            }
            sliceFrom("\u03B9\u03B5\u03C3\u03C4")
        } while (false)
        cursor = limit - v_1
        ket = cursor
        if (!(eqSB("\u03B5\u03C3\u03C4\u03B5"))) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        ket = cursor
        bra = cursor
        if (findAmongB(a_46) == 0) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        sliceFrom("\u03B9\u03B5\u03C3\u03C4")
        return true
    }

    private fun r_step5g(): Boolean {
        var v_1 = limit - cursor
        lab0@ do {
            ket = cursor
            if (findAmongB(a_47) == 0) {
                break@lab0
            }
            bra = cursor
            sliceDel()
            B_test1 = false
        } while (false)
        cursor = limit - v_1
        ket = cursor
        if (findAmongB(a_50) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        lab1@ do {
            var v_2 = limit - cursor
            lab2@ do {
                ket = cursor
                bra = cursor
                if (findAmongB(a_48) == 0) {
                    break@lab2
                }
                sliceFrom("\u03B7\u03BA")
                break@lab1
            } while (false)
            cursor = limit - v_2
            ket = cursor
            bra = cursor
            if (findAmongB(a_49) == 0) {
                return false
            }
            if (cursor > limitBackward) {
                return false
            }
            sliceFrom("\u03B7\u03BA")
        } while (false)
        return true
    }

    private fun r_step5h(): Boolean {
        ket = cursor
        if (findAmongB(a_53) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                ket = cursor
                bra = cursor
                if (findAmongB(a_51) == 0) {
                    break@lab1
                }
                sliceFrom("\u03BF\u03C5\u03C3")
                break@lab0
            } while (false)
            cursor = limit - v_1
            ket = cursor
            bra = cursor
            if (findAmongB(a_52) == 0) {
                return false
            }
            if (cursor > limitBackward) {
                return false
            }
            sliceFrom("\u03BF\u03C5\u03C3")
        } while (false)
        return true
    }

    private fun r_step5i(): Boolean {
        var among_var: Int = 0
        ket = cursor
        if (findAmongB(a_56) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                ket = cursor
                bra = cursor
                if (!(eqSB("\u03BA\u03BF\u03BB\u03BB"))) {
                    break@lab1
                }
                sliceFrom("\u03B1\u03B3")
                break@lab0
            } while (false)
            cursor = limit - v_1
            lab2@ do {
                var v_2 = limit - cursor
                lab3@ do {
                    ket = cursor
                    bra = cursor
                    among_var = findAmongB(a_54)
                    if (among_var == 0) {
                        break@lab3
                    }
                    when (among_var) {
                        1 -> {
                            sliceFrom("\u03B1\u03B3")
                        }
                    }
                    break@lab2
                } while (false)
                cursor = limit - v_2
                ket = cursor
                bra = cursor
                if (findAmongB(a_55) == 0) {
                    return false
                }
                if (cursor > limitBackward) {
                    return false
                }
                sliceFrom("\u03B1\u03B3")
            } while (false)
        } while (false)
        return true
    }

    private fun r_step5j(): Boolean {
        ket = cursor
        if (findAmongB(a_57) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        ket = cursor
        bra = cursor
        if (findAmongB(a_58) == 0) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        sliceFrom("\u03B7\u03C3")
        return true
    }

    private fun r_step5k(): Boolean {
        ket = cursor
        if (findAmongB(a_59) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        ket = cursor
        bra = cursor
        if (findAmongB(a_60) == 0) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        sliceFrom("\u03B7\u03C3\u03C4")
        return true
    }

    private fun r_step5l(): Boolean {
        ket = cursor
        if (findAmongB(a_61) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        ket = cursor
        bra = cursor
        if (findAmongB(a_62) == 0) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        sliceFrom("\u03BF\u03C5\u03BD")
        return true
    }

    private fun r_step5m(): Boolean {
        ket = cursor
        if (findAmongB(a_63) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        B_test1 = false
        ket = cursor
        bra = cursor
        if (findAmongB(a_64) == 0) {
            return false
        }
        if (cursor > limitBackward) {
            return false
        }
        sliceFrom("\u03BF\u03C5\u03BC")
        return true
    }

    private fun r_step6(): Boolean {
        var v_1 = limit - cursor
        lab0@ do {
            ket = cursor
            if (findAmongB(a_65) == 0) {
                break@lab0
            }
            bra = cursor
            sliceFrom("\u03BC\u03B1")
        } while (false)
        cursor = limit - v_1
        if (!(B_test1)) {
            return false
        }
        ket = cursor
        if (findAmongB(a_66) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        return true
    }

    private fun r_step7(): Boolean {
        ket = cursor
        if (findAmongB(a_67) == 0) {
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
        r_tolower()
        cursor = limit - v_1
        if (!r_has_min_length()) {
            return false
        }
        B_test1 = true
        var v_2 = limit - cursor
        r_step1()
        cursor = limit - v_2
        var v_3 = limit - cursor
        r_steps1()
        cursor = limit - v_3
        var v_4 = limit - cursor
        r_steps2()
        cursor = limit - v_4
        var v_5 = limit - cursor
        r_steps3()
        cursor = limit - v_5
        var v_6 = limit - cursor
        r_steps4()
        cursor = limit - v_6
        var v_7 = limit - cursor
        r_steps5()
        cursor = limit - v_7
        var v_8 = limit - cursor
        r_steps6()
        cursor = limit - v_8
        var v_9 = limit - cursor
        r_steps7()
        cursor = limit - v_9
        var v_10 = limit - cursor
        r_steps8()
        cursor = limit - v_10
        var v_11 = limit - cursor
        r_steps9()
        cursor = limit - v_11
        var v_12 = limit - cursor
        r_steps10()
        cursor = limit - v_12
        var v_13 = limit - cursor
        r_step2a()
        cursor = limit - v_13
        var v_14 = limit - cursor
        r_step2b()
        cursor = limit - v_14
        var v_15 = limit - cursor
        r_step2c()
        cursor = limit - v_15
        var v_16 = limit - cursor
        r_step2d()
        cursor = limit - v_16
        var v_17 = limit - cursor
        r_step3()
        cursor = limit - v_17
        var v_18 = limit - cursor
        r_step4()
        cursor = limit - v_18
        var v_19 = limit - cursor
        r_step5a()
        cursor = limit - v_19
        var v_20 = limit - cursor
        r_step5b()
        cursor = limit - v_20
        var v_21 = limit - cursor
        r_step5c()
        cursor = limit - v_21
        var v_22 = limit - cursor
        r_step5d()
        cursor = limit - v_22
        var v_23 = limit - cursor
        r_step5e()
        cursor = limit - v_23
        var v_24 = limit - cursor
        r_step5f()
        cursor = limit - v_24
        var v_25 = limit - cursor
        r_step5g()
        cursor = limit - v_25
        var v_26 = limit - cursor
        r_step5h()
        cursor = limit - v_26
        var v_27 = limit - cursor
        r_step5j()
        cursor = limit - v_27
        var v_28 = limit - cursor
        r_step5i()
        cursor = limit - v_28
        var v_29 = limit - cursor
        r_step5k()
        cursor = limit - v_29
        var v_30 = limit - cursor
        r_step5l()
        cursor = limit - v_30
        var v_31 = limit - cursor
        r_step5m()
        cursor = limit - v_31
        var v_32 = limit - cursor
        r_step6()
        cursor = limit - v_32
        var v_33 = limit - cursor
        r_step7()
        cursor = limit - v_33
        cursor = limitBackward
        return true
    }
}

internal class HindiSnowballStemmer : SnowballProgram() {
    private companion object {
        val a_0 = arrayOf(
            Among("\u0906\u0901", -1, -1),
            Among("\u093E\u0901", -1, -1),
            Among("\u0907\u092F\u093E\u0901", 1, -1),
            Among("\u0906\u0907\u092F\u093E\u0901", 2, -1),
            Among("\u093E\u0907\u092F\u093E\u0901", 2, -1),
            Among("\u093F\u092F\u093E\u0901", 1, -1),
            Among("\u0906\u0902", -1, -1),
            Among("\u0909\u0906\u0902", 6, -1),
            Among("\u0941\u0906\u0902", 6, -1),
            Among("\u0908\u0902", -1, -1),
            Among("\u0906\u0908\u0902", 9, -1),
            Among("\u093E\u0908\u0902", 9, -1),
            Among("\u090F\u0902", -1, -1),
            Among("\u0906\u090F\u0902", 12, -1),
            Among("\u0909\u090F\u0902", 12, -1),
            Among("\u093E\u090F\u0902", 12, -1),
            Among("\u0924\u093E\u090F\u0902", 15, -1) { (this as HindiSnowballStemmer).r_CONSONANT() },
            Among("\u0905\u0924\u093E\u090F\u0902", 16, -1),
            Among("\u0928\u093E\u090F\u0902", 15, -1) { (this as HindiSnowballStemmer).r_CONSONANT() },
            Among("\u0905\u0928\u093E\u090F\u0902", 18, -1),
            Among("\u0941\u090F\u0902", 12, -1),
            Among("\u0913\u0902", -1, -1),
            Among("\u0906\u0913\u0902", 21, -1),
            Among("\u0909\u0913\u0902", 21, -1),
            Among("\u093E\u0913\u0902", 21, -1),
            Among("\u0924\u093E\u0913\u0902", 24, -1) { (this as HindiSnowballStemmer).r_CONSONANT() },
            Among("\u0905\u0924\u093E\u0913\u0902", 25, -1),
            Among("\u0928\u093E\u0913\u0902", 24, -1) { (this as HindiSnowballStemmer).r_CONSONANT() },
            Among("\u0905\u0928\u093E\u0913\u0902", 27, -1),
            Among("\u0941\u0913\u0902", 21, -1),
            Among("\u093E\u0902", -1, -1),
            Among("\u0907\u092F\u093E\u0902", 30, -1),
            Among("\u0906\u0907\u092F\u093E\u0902", 31, -1),
            Among("\u093E\u0907\u092F\u093E\u0902", 31, -1),
            Among("\u093F\u092F\u093E\u0902", 30, -1),
            Among("\u0940\u0902", -1, -1),
            Among("\u0924\u0940\u0902", 35, -1) { (this as HindiSnowballStemmer).r_CONSONANT() },
            Among("\u0905\u0924\u0940\u0902", 36, -1),
            Among("\u0906\u0924\u0940\u0902", 36, -1),
            Among("\u093E\u0924\u0940\u0902", 36, -1),
            Among("\u0947\u0902", -1, -1),
            Among("\u094B\u0902", -1, -1),
            Among("\u0907\u092F\u094B\u0902", 41, -1),
            Among("\u0906\u0907\u092F\u094B\u0902", 42, -1),
            Among("\u093E\u0907\u092F\u094B\u0902", 42, -1),
            Among("\u093F\u092F\u094B\u0902", 41, -1),
            Among("\u0905", -1, -1),
            Among("\u0906", -1, -1),
            Among("\u0907", -1, -1),
            Among("\u0908", -1, -1),
            Among("\u0906\u0908", 49, -1),
            Among("\u093E\u0908", 49, -1),
            Among("\u0909", -1, -1),
            Among("\u090A", -1, -1),
            Among("\u090F", -1, -1),
            Among("\u0906\u090F", 54, -1),
            Among("\u0907\u090F", 54, -1),
            Among("\u0906\u0907\u090F", 56, -1),
            Among("\u093E\u0907\u090F", 56, -1),
            Among("\u093E\u090F", 54, -1),
            Among("\u093F\u090F", 54, -1),
            Among("\u0913", -1, -1),
            Among("\u0906\u0913", 61, -1),
            Among("\u093E\u0913", 61, -1),
            Among("\u0915\u0930", -1, -1) { (this as HindiSnowballStemmer).r_CONSONANT() },
            Among("\u0905\u0915\u0930", 64, -1),
            Among("\u0906\u0915\u0930", 64, -1),
            Among("\u093E\u0915\u0930", 64, -1),
            Among("\u093E", -1, -1),
            Among("\u090A\u0902\u0917\u093E", 68, -1),
            Among("\u0906\u090A\u0902\u0917\u093E", 69, -1),
            Among("\u093E\u090A\u0902\u0917\u093E", 69, -1),
            Among("\u0942\u0902\u0917\u093E", 68, -1),
            Among("\u090F\u0917\u093E", 68, -1),
            Among("\u0906\u090F\u0917\u093E", 73, -1),
            Among("\u093E\u090F\u0917\u093E", 73, -1),
            Among("\u0947\u0917\u093E", 68, -1),
            Among("\u0924\u093E", 68, -1) { (this as HindiSnowballStemmer).r_CONSONANT() },
            Among("\u0905\u0924\u093E", 77, -1),
            Among("\u0906\u0924\u093E", 77, -1),
            Among("\u093E\u0924\u093E", 77, -1),
            Among("\u0928\u093E", 68, -1) { (this as HindiSnowballStemmer).r_CONSONANT() },
            Among("\u0905\u0928\u093E", 81, -1),
            Among("\u0906\u0928\u093E", 81, -1),
            Among("\u093E\u0928\u093E", 81, -1),
            Among("\u0906\u092F\u093E", 68, -1),
            Among("\u093E\u092F\u093E", 68, -1),
            Among("\u093F", -1, -1),
            Among("\u0940", -1, -1),
            Among("\u090A\u0902\u0917\u0940", 88, -1),
            Among("\u0906\u090A\u0902\u0917\u0940", 89, -1),
            Among("\u093E\u090A\u0902\u0917\u0940", 89, -1),
            Among("\u090F\u0902\u0917\u0940", 88, -1),
            Among("\u0906\u090F\u0902\u0917\u0940", 92, -1),
            Among("\u093E\u090F\u0902\u0917\u0940", 92, -1),
            Among("\u0942\u0902\u0917\u0940", 88, -1),
            Among("\u0947\u0902\u0917\u0940", 88, -1),
            Among("\u090F\u0917\u0940", 88, -1),
            Among("\u0906\u090F\u0917\u0940", 97, -1),
            Among("\u093E\u090F\u0917\u0940", 97, -1),
            Among("\u0913\u0917\u0940", 88, -1),
            Among("\u0906\u0913\u0917\u0940", 100, -1),
            Among("\u093E\u0913\u0917\u0940", 100, -1),
            Among("\u0947\u0917\u0940", 88, -1),
            Among("\u094B\u0917\u0940", 88, -1),
            Among("\u0924\u0940", 88, -1) { (this as HindiSnowballStemmer).r_CONSONANT() },
            Among("\u0905\u0924\u0940", 105, -1),
            Among("\u0906\u0924\u0940", 105, -1),
            Among("\u093E\u0924\u0940", 105, -1),
            Among("\u0928\u0940", 88, -1) { (this as HindiSnowballStemmer).r_CONSONANT() },
            Among("\u0905\u0928\u0940", 109, -1),
            Among("\u0941", -1, -1),
            Among("\u0942", -1, -1),
            Among("\u0947", -1, -1),
            Among("\u090F\u0902\u0917\u0947", 113, -1),
            Among("\u0906\u090F\u0902\u0917\u0947", 114, -1),
            Among("\u093E\u090F\u0902\u0917\u0947", 114, -1),
            Among("\u0947\u0902\u0917\u0947", 113, -1),
            Among("\u0913\u0917\u0947", 113, -1),
            Among("\u0906\u0913\u0917\u0947", 118, -1),
            Among("\u093E\u0913\u0917\u0947", 118, -1),
            Among("\u094B\u0917\u0947", 113, -1),
            Among("\u0924\u0947", 113, -1) { (this as HindiSnowballStemmer).r_CONSONANT() },
            Among("\u0905\u0924\u0947", 122, -1),
            Among("\u0906\u0924\u0947", 122, -1),
            Among("\u093E\u0924\u0947", 122, -1),
            Among("\u0928\u0947", 113, -1) { (this as HindiSnowballStemmer).r_CONSONANT() },
            Among("\u0905\u0928\u0947", 126, -1),
            Among("\u0906\u0928\u0947", 126, -1),
            Among("\u093E\u0928\u0947", 126, -1),
            Among("\u094B", -1, -1),
            Among("\u094D", -1, -1)
        )
        val g_consonant = charArrayOf(Char(255), Char(255), Char(255), Char(255), Char(159), Char(0), Char(0), Char(0), Char(248), Char(7))
    }

    internal fun r_CONSONANT(): Boolean {
        if (!(inGroupingB(g_consonant, 2325, 2399))) {
            return false
        }
        return true
    }

    override fun stem(): Boolean {
        if (cursor >= limit) {
            return false
        }
        cursor++
        limitBackward = cursor
        cursor = limit
        ket = cursor
        if (findAmongB(a_0) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        cursor = limitBackward
        return true
    }
}

internal class IndonesianSnowballStemmer : SnowballProgram() {
    private companion object {
        val a_0 = arrayOf(
            Among("kah", -1, 1),
            Among("lah", -1, 1),
            Among("pun", -1, 1)
        )
        val a_1 = arrayOf(
            Among("nya", -1, 1),
            Among("ku", -1, 1),
            Among("mu", -1, 1)
        )
        val a_2 = arrayOf(
            Among("i", -1, 1) { (this as IndonesianSnowballStemmer).r_SUFFIX_I_OK() },
            Among("an", -1, 1) { (this as IndonesianSnowballStemmer).r_SUFFIX_AN_OK() },
            Among("kan", 1, 1) { (this as IndonesianSnowballStemmer).r_SUFFIX_KAN_OK() }
        )
        val a_3 = arrayOf(
            Among("di", -1, 1),
            Among("ke", -1, 2),
            Among("me", -1, 1),
            Among("mem", 2, 5),
            Among("men", 2, 1),
            Among("meng", 4, 1),
            Among("meny", 4, 3) { (this as IndonesianSnowballStemmer).r_VOWEL() },
            Among("pem", -1, 6),
            Among("pen", -1, 2),
            Among("peng", 8, 2),
            Among("peny", 8, 4) { (this as IndonesianSnowballStemmer).r_VOWEL() },
            Among("ter", -1, 1)
        )
        val a_4 = arrayOf(
            Among("be", -1, 3) { (this as IndonesianSnowballStemmer).r_KER() },
            Among("belajar", 0, 4),
            Among("ber", 0, 3),
            Among("pe", -1, 1),
            Among("pelajar", 3, 2),
            Among("per", 3, 1)
        )
        val g_vowel = charArrayOf(Char(17), Char(65), Char(16))
    }

    private var I_prefix: Int = 0
    private var I_measure: Int = 0

    private fun r_remove_particle(): Boolean {
        ket = cursor
        if (findAmongB(a_0) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        I_measure -= 1
        return true
    }

    private fun r_remove_possessive_pronoun(): Boolean {
        ket = cursor
        if (findAmongB(a_1) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        I_measure -= 1
        return true
    }

    internal fun r_SUFFIX_KAN_OK(): Boolean {
        if (I_prefix == 3) {
            return false
        }
        if (I_prefix == 2) {
            return false
        }
        return true
    }

    internal fun r_SUFFIX_AN_OK(): Boolean {
        return I_prefix != 1
    }

    internal fun r_SUFFIX_I_OK(): Boolean {
        if (I_prefix > 2) {
            return false
        }
        run {
            var v_1 = limit - cursor
            lab0@ do {
                if (!(eqSB("s"))) {
                    break@lab0
                }
                return false
            } while (false)
            cursor = limit - v_1
        }
        return true
    }

    private fun r_remove_suffix(): Boolean {
        ket = cursor
        if (findAmongB(a_2) == 0) {
            return false
        }
        bra = cursor
        sliceDel()
        I_measure -= 1
        return true
    }

    internal fun r_VOWEL(): Boolean {
        if (!(inGrouping(g_vowel, 97, 117))) {
            return false
        }
        return true
    }

    internal fun r_KER(): Boolean {
        if (!(outGrouping(g_vowel, 97, 117))) {
            return false
        }
        if (!(eqS("er"))) {
            return false
        }
        return true
    }

    private fun r_remove_first_order_prefix(): Boolean {
        var among_var: Int = 0
        bra = cursor
        among_var = findAmong(a_3)
        if (among_var == 0) {
            return false
        }
        ket = cursor
        when (among_var) {
            1 -> {
                sliceDel()
                I_prefix = 1
                I_measure -= 1
            }
            2 -> {
                sliceDel()
                I_prefix = 3
                I_measure -= 1
            }
            3 -> {
                I_prefix = 1
                sliceFrom("s")
                I_measure -= 1
            }
            4 -> {
                I_prefix = 3
                sliceFrom("s")
                I_measure -= 1
            }
            5 -> {
                I_prefix = 1
                I_measure -= 1
                lab0@ do {
                    var v_1 = cursor
                    lab1@ do {
                        var v_2 = cursor
                        if (!(inGrouping(g_vowel, 97, 117))) {
                            break@lab1
                        }
                        cursor = v_2
                        sliceFrom("p")
                        break@lab0
                    } while (false)
                    cursor = v_1
                    sliceDel()
                } while (false)
            }
            6 -> {
                I_prefix = 3
                I_measure -= 1
                lab2@ do {
                    var v_3 = cursor
                    lab3@ do {
                        var v_4 = cursor
                        if (!(inGrouping(g_vowel, 97, 117))) {
                            break@lab3
                        }
                        cursor = v_4
                        sliceFrom("p")
                        break@lab2
                    } while (false)
                    cursor = v_3
                    sliceDel()
                } while (false)
            }
        }
        return true
    }

    private fun r_remove_second_order_prefix(): Boolean {
        var among_var: Int = 0
        bra = cursor
        among_var = findAmong(a_4)
        if (among_var == 0) {
            return false
        }
        ket = cursor
        when (among_var) {
            1 -> {
                sliceDel()
                I_prefix = 2
                I_measure -= 1
            }
            2 -> {
                sliceFrom("ajar")
                I_measure -= 1
            }
            3 -> {
                sliceDel()
                I_prefix = 4
                I_measure -= 1
            }
            4 -> {
                sliceFrom("ajar")
                I_prefix = 4
                I_measure -= 1
            }
        }
        return true
    }

    override fun stem(): Boolean {
        I_measure = 0
        var v_1 = cursor
        lab0@ do {
            wloop1@ while (true) {
                var v_2 = cursor
                lab1@ do {
                    golab2@ while (true) {
                        lab3@ do {
                            if (!(inGrouping(g_vowel, 97, 117))) {
                                break@lab3
                            }
                            break@golab2
                        } while (false)
                        if (cursor >= limit) {
                            break@lab1
                        }
                        cursor++
                    }
                    I_measure += 1
                    continue@wloop1
                } while (false)
                cursor = v_2
                break@wloop1
            }
        } while (false)
        cursor = v_1
        if (I_measure <= 2) {
            return false
        }
        I_prefix = 0
        limitBackward = cursor
        cursor = limit
        var v_4 = limit - cursor
        r_remove_particle()
        cursor = limit - v_4
        if (I_measure <= 2) {
            return false
        }
        var v_5 = limit - cursor
        r_remove_possessive_pronoun()
        cursor = limit - v_5
        cursor = limitBackward
        if (I_measure <= 2) {
            return false
        }
        lab4@ do {
            var v_6 = cursor
            lab5@ do {
                var v_7 = cursor
                if (!r_remove_first_order_prefix()) {
                    break@lab5
                }
                var v_8 = cursor
                lab6@ do {
                    var v_9 = cursor
                    if (I_measure <= 2) {
                        break@lab6
                    }
                    limitBackward = cursor
                    cursor = limit
                    if (!r_remove_suffix()) {
                        break@lab6
                    }
                    cursor = limitBackward
                    cursor = v_9
                    if (I_measure <= 2) {
                        break@lab6
                    }
                    if (!r_remove_second_order_prefix()) {
                        break@lab6
                    }
                } while (false)
                cursor = v_8
                cursor = v_7
                break@lab4
            } while (false)
            cursor = v_6
            var v_10 = cursor
            r_remove_second_order_prefix()
            cursor = v_10
            var v_11 = cursor
            lab7@ do {
                if (I_measure <= 2) {
                    break@lab7
                }
                limitBackward = cursor
                cursor = limit
                if (!r_remove_suffix()) {
                    break@lab7
                }
                cursor = limitBackward
            } while (false)
            cursor = v_11
        } while (false)
        return true
    }
}
