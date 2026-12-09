package com.oddlyclever.kucene.analysis

/**
 * Pure Kotlin Multiplatform Snowball stemmers for Italian, Spanish, Portuguese, and Yiddish.
 *
 * Ported directly from Apache Lucene 10.6.0's Snowball stemmer implementations so behavior
 * matches `org.apache.lucene.analysis.snowball.SnowballFilter` across all Kotlin Multiplatform targets.
 */
internal class ItalianSnowballStemmer : SnowballProgram() {
    private companion object {
        val a_0 = arrayOf(
            Among("", -1, 7),
            Among("qu", 0, 6),
            Among("\u00E1", 0, 1),
            Among("\u00E9", 0, 2),
            Among("\u00ED", 0, 3),
            Among("\u00F3", 0, 4),
            Among("\u00FA", 0, 5)
        )
        val a_1 = arrayOf(
            Among("", -1, 3),
            Among("I", 0, 1),
            Among("U", 0, 2)
        )
        val a_2 = arrayOf(
            Among("la", -1, -1),
            Among("cela", 0, -1),
            Among("gliela", 0, -1),
            Among("mela", 0, -1),
            Among("tela", 0, -1),
            Among("vela", 0, -1),
            Among("le", -1, -1),
            Among("cele", 6, -1),
            Among("gliele", 6, -1),
            Among("mele", 6, -1),
            Among("tele", 6, -1),
            Among("vele", 6, -1),
            Among("ne", -1, -1),
            Among("cene", 12, -1),
            Among("gliene", 12, -1),
            Among("mene", 12, -1),
            Among("sene", 12, -1),
            Among("tene", 12, -1),
            Among("vene", 12, -1),
            Among("ci", -1, -1),
            Among("li", -1, -1),
            Among("celi", 20, -1),
            Among("glieli", 20, -1),
            Among("meli", 20, -1),
            Among("teli", 20, -1),
            Among("veli", 20, -1),
            Among("gli", 20, -1),
            Among("mi", -1, -1),
            Among("si", -1, -1),
            Among("ti", -1, -1),
            Among("vi", -1, -1),
            Among("lo", -1, -1),
            Among("celo", 31, -1),
            Among("glielo", 31, -1),
            Among("melo", 31, -1),
            Among("telo", 31, -1),
            Among("velo", 31, -1)
        )
        val a_3 = arrayOf(
            Among("ando", -1, 1),
            Among("endo", -1, 1),
            Among("ar", -1, 2),
            Among("er", -1, 2),
            Among("ir", -1, 2)
        )
        val a_4 = arrayOf(
            Among("ic", -1, -1),
            Among("abil", -1, -1),
            Among("os", -1, -1),
            Among("iv", -1, 1)
        )
        val a_5 = arrayOf(
            Among("ic", -1, 1),
            Among("abil", -1, 1),
            Among("iv", -1, 1)
        )
        val a_6 = arrayOf(
            Among("ica", -1, 1),
            Among("logia", -1, 3),
            Among("osa", -1, 1),
            Among("ista", -1, 1),
            Among("iva", -1, 9),
            Among("anza", -1, 1),
            Among("enza", -1, 5),
            Among("ice", -1, 1),
            Among("atrice", 7, 1),
            Among("iche", -1, 1),
            Among("logie", -1, 3),
            Among("abile", -1, 1),
            Among("ibile", -1, 1),
            Among("usione", -1, 4),
            Among("azione", -1, 2),
            Among("uzione", -1, 4),
            Among("atore", -1, 2),
            Among("ose", -1, 1),
            Among("ante", -1, 1),
            Among("mente", -1, 1),
            Among("amente", 19, 7),
            Among("iste", -1, 1),
            Among("ive", -1, 9),
            Among("anze", -1, 1),
            Among("enze", -1, 5),
            Among("ici", -1, 1),
            Among("atrici", 25, 1),
            Among("ichi", -1, 1),
            Among("abili", -1, 1),
            Among("ibili", -1, 1),
            Among("ismi", -1, 1),
            Among("usioni", -1, 4),
            Among("azioni", -1, 2),
            Among("uzioni", -1, 4),
            Among("atori", -1, 2),
            Among("osi", -1, 1),
            Among("anti", -1, 1),
            Among("amenti", -1, 6),
            Among("imenti", -1, 6),
            Among("isti", -1, 1),
            Among("ivi", -1, 9),
            Among("ico", -1, 1),
            Among("ismo", -1, 1),
            Among("oso", -1, 1),
            Among("amento", -1, 6),
            Among("imento", -1, 6),
            Among("ivo", -1, 9),
            Among("it\u00E0", -1, 8),
            Among("ist\u00E0", -1, 1),
            Among("ist\u00E8", -1, 1),
            Among("ist\u00EC", -1, 1)
        )
        val a_7 = arrayOf(
            Among("isca", -1, 1),
            Among("enda", -1, 1),
            Among("ata", -1, 1),
            Among("ita", -1, 1),
            Among("uta", -1, 1),
            Among("ava", -1, 1),
            Among("eva", -1, 1),
            Among("iva", -1, 1),
            Among("erebbe", -1, 1),
            Among("irebbe", -1, 1),
            Among("isce", -1, 1),
            Among("ende", -1, 1),
            Among("are", -1, 1),
            Among("ere", -1, 1),
            Among("ire", -1, 1),
            Among("asse", -1, 1),
            Among("ate", -1, 1),
            Among("avate", 16, 1),
            Among("evate", 16, 1),
            Among("ivate", 16, 1),
            Among("ete", -1, 1),
            Among("erete", 20, 1),
            Among("irete", 20, 1),
            Among("ite", -1, 1),
            Among("ereste", -1, 1),
            Among("ireste", -1, 1),
            Among("ute", -1, 1),
            Among("erai", -1, 1),
            Among("irai", -1, 1),
            Among("isci", -1, 1),
            Among("endi", -1, 1),
            Among("erei", -1, 1),
            Among("irei", -1, 1),
            Among("assi", -1, 1),
            Among("ati", -1, 1),
            Among("iti", -1, 1),
            Among("eresti", -1, 1),
            Among("iresti", -1, 1),
            Among("uti", -1, 1),
            Among("avi", -1, 1),
            Among("evi", -1, 1),
            Among("ivi", -1, 1),
            Among("isco", -1, 1),
            Among("ando", -1, 1),
            Among("endo", -1, 1),
            Among("Yamo", -1, 1),
            Among("iamo", -1, 1),
            Among("avamo", -1, 1),
            Among("evamo", -1, 1),
            Among("ivamo", -1, 1),
            Among("eremo", -1, 1),
            Among("iremo", -1, 1),
            Among("assimo", -1, 1),
            Among("ammo", -1, 1),
            Among("emmo", -1, 1),
            Among("eremmo", 54, 1),
            Among("iremmo", 54, 1),
            Among("immo", -1, 1),
            Among("ano", -1, 1),
            Among("iscano", 58, 1),
            Among("avano", 58, 1),
            Among("evano", 58, 1),
            Among("ivano", 58, 1),
            Among("eranno", -1, 1),
            Among("iranno", -1, 1),
            Among("ono", -1, 1),
            Among("iscono", 65, 1),
            Among("arono", 65, 1),
            Among("erono", 65, 1),
            Among("irono", 65, 1),
            Among("erebbero", -1, 1),
            Among("irebbero", -1, 1),
            Among("assero", -1, 1),
            Among("essero", -1, 1),
            Among("issero", -1, 1),
            Among("ato", -1, 1),
            Among("ito", -1, 1),
            Among("uto", -1, 1),
            Among("avo", -1, 1),
            Among("evo", -1, 1),
            Among("ivo", -1, 1),
            Among("ar", -1, 1),
            Among("ir", -1, 1),
            Among("er\u00E0", -1, 1),
            Among("ir\u00E0", -1, 1),
            Among("er\u00F2", -1, 1),
            Among("ir\u00F2", -1, 1)
        )
        val g_v = charArrayOf(Char(17), Char(65), Char(16), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(128), Char(128), Char(8), Char(2), Char(1))
        val g_AEIO = charArrayOf(Char(17), Char(65), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(128), Char(128), Char(8), Char(2))
        val g_CG = charArrayOf(Char(17))
    }

    private var I_p2: Int = 0
    private var I_p1: Int = 0
    private var I_pV: Int = 0

    private fun r_prelude(): Boolean {
        var among_var: Int = 0
        var v_1 = cursor
        wloop1@ while (true) {
            var v_2 = cursor
            lab0@ do {
                bra = cursor
                among_var = findAmong(a_0)
                ket = cursor
                when (among_var) {
                    1 -> {
                        sliceFrom("\u00E0")
                    }
                    2 -> {
                        sliceFrom("\u00E8")
                    }
                    3 -> {
                        sliceFrom("\u00EC")
                    }
                    4 -> {
                        sliceFrom("\u00F2")
                    }
                    5 -> {
                        sliceFrom("\u00F9")
                    }
                    6 -> {
                        sliceFrom("qU")
                    }
                    7 -> {
                        if (cursor >= limit) {
                            break@lab0
                        }
                        cursor++
                    }
                }
                continue@wloop1
            } while (false)
            cursor = v_2
            break@wloop1
        }
        cursor = v_1
        wloop2@ while (true) {
            var v_3 = cursor
            lab1@ do {
                golab2@ while (true) {
                    var v_4 = cursor
                    lab3@ do {
                        if (!(inGrouping(g_v, 97, 249))) {
                            break@lab3
                        }
                        bra = cursor
                        lab4@ do {
                            var v_5 = cursor
                            lab5@ do {
                                if (!(eqS("u"))) {
                                    break@lab5
                                }
                                ket = cursor
                                if (!(inGrouping(g_v, 97, 249))) {
                                    break@lab5
                                }
                                sliceFrom("U")
                                break@lab4
                            } while (false)
                            cursor = v_5
                            if (!(eqS("i"))) {
                                break@lab3
                            }
                            ket = cursor
                            if (!(inGrouping(g_v, 97, 249))) {
                                break@lab3
                            }
                            sliceFrom("I")
                        } while (false)
                        cursor = v_4
                        break@golab2
                    } while (false)
                    cursor = v_4
                    if (cursor >= limit) {
                        break@lab1
                    }
                    cursor++
                }
                continue@wloop2
            } while (false)
            cursor = v_3
            break@wloop2
        }
        return true
    }

    private fun r_mark_regions(): Boolean {
        I_pV = limit
        I_p1 = limit
        I_p2 = limit
        var v_1 = cursor
        lab0@ do {
            lab1@ do {
                var v_2 = cursor
                lab2@ do {
                    if (!(inGrouping(g_v, 97, 249))) {
                        break@lab2
                    }
                    lab3@ do {
                        var v_3 = cursor
                        lab4@ do {
                            if (!(outGrouping(g_v, 97, 249))) {
                                break@lab4
                            }
                            golab5@ while (true) {
                                lab6@ do {
                                    if (!(inGrouping(g_v, 97, 249))) {
                                        break@lab6
                                    }
                                    break@golab5
                                } while (false)
                                if (cursor >= limit) {
                                    break@lab4
                                }
                                cursor++
                            }
                            break@lab3
                        } while (false)
                        cursor = v_3
                        if (!(inGrouping(g_v, 97, 249))) {
                            break@lab2
                        }
                        golab7@ while (true) {
                            lab8@ do {
                                if (!(outGrouping(g_v, 97, 249))) {
                                    break@lab8
                                }
                                break@golab7
                            } while (false)
                            if (cursor >= limit) {
                                break@lab2
                            }
                            cursor++
                        }
                    } while (false)
                    break@lab1
                } while (false)
                cursor = v_2
                if (!(outGrouping(g_v, 97, 249))) {
                    break@lab0
                }
                lab9@ do {
                    var v_6 = cursor
                    lab10@ do {
                        if (!(outGrouping(g_v, 97, 249))) {
                            break@lab10
                        }
                        golab11@ while (true) {
                            lab12@ do {
                                if (!(inGrouping(g_v, 97, 249))) {
                                    break@lab12
                                }
                                break@golab11
                            } while (false)
                            if (cursor >= limit) {
                                break@lab10
                            }
                            cursor++
                        }
                        break@lab9
                    } while (false)
                    cursor = v_6
                    if (!(inGrouping(g_v, 97, 249))) {
                        break@lab0
                    }
                    if (cursor >= limit) {
                        break@lab0
                    }
                    cursor++
                } while (false)
            } while (false)
            I_pV = cursor
        } while (false)
        cursor = v_1
        var v_8 = cursor
        lab13@ do {
            golab14@ while (true) {
                lab15@ do {
                    if (!(inGrouping(g_v, 97, 249))) {
                        break@lab15
                    }
                    break@golab14
                } while (false)
                if (cursor >= limit) {
                    break@lab13
                }
                cursor++
            }
            golab16@ while (true) {
                lab17@ do {
                    if (!(outGrouping(g_v, 97, 249))) {
                        break@lab17
                    }
                    break@golab16
                } while (false)
                if (cursor >= limit) {
                    break@lab13
                }
                cursor++
            }
            I_p1 = cursor
            golab18@ while (true) {
                lab19@ do {
                    if (!(inGrouping(g_v, 97, 249))) {
                        break@lab19
                    }
                    break@golab18
                } while (false)
                if (cursor >= limit) {
                    break@lab13
                }
                cursor++
            }
            golab20@ while (true) {
                lab21@ do {
                    if (!(outGrouping(g_v, 97, 249))) {
                        break@lab21
                    }
                    break@golab20
                } while (false)
                if (cursor >= limit) {
                    break@lab13
                }
                cursor++
            }
            I_p2 = cursor
        } while (false)
        cursor = v_8
        return true
    }

    private fun r_postlude(): Boolean {
        var among_var: Int = 0
        wloop3@ while (true) {
            var v_1 = cursor
            lab0@ do {
                bra = cursor
                among_var = findAmong(a_1)
                ket = cursor
                when (among_var) {
                    1 -> {
                        sliceFrom("i")
                    }
                    2 -> {
                        sliceFrom("u")
                    }
                    3 -> {
                        if (cursor >= limit) {
                            break@lab0
                        }
                        cursor++
                    }
                }
                continue@wloop3
            } while (false)
            cursor = v_1
            break@wloop3
        }
        return true
    }

    private fun r_RV(): Boolean {
        return I_pV <= cursor
    }

    private fun r_R1(): Boolean {
        return I_p1 <= cursor
    }

    private fun r_R2(): Boolean {
        return I_p2 <= cursor
    }

    private fun r_attached_pronoun(): Boolean {
        var among_var: Int = 0
        ket = cursor
        if (findAmongB(a_2) == 0) {
            return false
        }
        bra = cursor
        among_var = findAmongB(a_3)
        if (among_var == 0) {
            return false
        }
        if (!r_RV()) {
            return false
        }
        when (among_var) {
            1 -> {
                sliceDel()
            }
            2 -> {
                sliceFrom("e")
            }
        }
        return true
    }

    private fun r_standard_suffix(): Boolean {
        var among_var: Int = 0
        ket = cursor
        among_var = findAmongB(a_6)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> {
                if (!r_R2()) {
                    return false
                }
                sliceDel()
            }
            2 -> {
                if (!r_R2()) {
                    return false
                }
                sliceDel()
                var v_1 = limit - cursor
                lab0@ do {
                    ket = cursor
                    if (!(eqSB("ic"))) {
                        cursor = limit - v_1
                        break@lab0
                    }
                    bra = cursor
                    if (!r_R2()) {
                        cursor = limit - v_1
                        break@lab0
                    }
                    sliceDel()
                } while (false)
            }
            3 -> {
                if (!r_R2()) {
                    return false
                }
                sliceFrom("log")
            }
            4 -> {
                if (!r_R2()) {
                    return false
                }
                sliceFrom("u")
            }
            5 -> {
                if (!r_R2()) {
                    return false
                }
                sliceFrom("ente")
            }
            6 -> {
                if (!r_RV()) {
                    return false
                }
                sliceDel()
            }
            7 -> {
                if (!r_R1()) {
                    return false
                }
                sliceDel()
                var v_2 = limit - cursor
                lab1@ do {
                    ket = cursor
                    among_var = findAmongB(a_4)
                    if (among_var == 0) {
                        cursor = limit - v_2
                        break@lab1
                    }
                    bra = cursor
                    if (!r_R2()) {
                        cursor = limit - v_2
                        break@lab1
                    }
                    sliceDel()
                    when (among_var) {
                        1 -> {
                            ket = cursor
                            if (!(eqSB("at"))) {
                                cursor = limit - v_2
                                break@lab1
                            }
                            bra = cursor
                            if (!r_R2()) {
                                cursor = limit - v_2
                                break@lab1
                            }
                            sliceDel()
                        }
                    }
                } while (false)
            }
            8 -> {
                if (!r_R2()) {
                    return false
                }
                sliceDel()
                var v_3 = limit - cursor
                lab2@ do {
                    ket = cursor
                    if (findAmongB(a_5) == 0) {
                        cursor = limit - v_3
                        break@lab2
                    }
                    bra = cursor
                    if (!r_R2()) {
                        cursor = limit - v_3
                        break@lab2
                    }
                    sliceDel()
                } while (false)
            }
            9 -> {
                if (!r_R2()) {
                    return false
                }
                sliceDel()
                var v_4 = limit - cursor
                lab3@ do {
                    ket = cursor
                    if (!(eqSB("at"))) {
                        cursor = limit - v_4
                        break@lab3
                    }
                    bra = cursor
                    if (!r_R2()) {
                        cursor = limit - v_4
                        break@lab3
                    }
                    sliceDel()
                    ket = cursor
                    if (!(eqSB("ic"))) {
                        cursor = limit - v_4
                        break@lab3
                    }
                    bra = cursor
                    if (!r_R2()) {
                        cursor = limit - v_4
                        break@lab3
                    }
                    sliceDel()
                } while (false)
            }
        }
        return true
    }

    private fun r_verb_suffix(): Boolean {
        if (cursor < I_pV) {
            return false
        }
        var v_2 = limitBackward
        limitBackward = I_pV
        ket = cursor
        if (findAmongB(a_7) == 0) {
            limitBackward = v_2
            return false
        }
        bra = cursor
        sliceDel()
        limitBackward = v_2
        return true
    }

    private fun r_vowel_suffix(): Boolean {
        var v_1 = limit - cursor
        lab0@ do {
            ket = cursor
            if (!(inGroupingB(g_AEIO, 97, 242))) {
                cursor = limit - v_1
                break@lab0
            }
            bra = cursor
            if (!r_RV()) {
                cursor = limit - v_1
                break@lab0
            }
            sliceDel()
            ket = cursor
            if (!(eqSB("i"))) {
                cursor = limit - v_1
                break@lab0
            }
            bra = cursor
            if (!r_RV()) {
                cursor = limit - v_1
                break@lab0
            }
            sliceDel()
        } while (false)
        var v_2 = limit - cursor
        lab1@ do {
            ket = cursor
            if (!(eqSB("h"))) {
                cursor = limit - v_2
                break@lab1
            }
            bra = cursor
            if (!(inGroupingB(g_CG, 99, 103))) {
                cursor = limit - v_2
                break@lab1
            }
            if (!r_RV()) {
                cursor = limit - v_2
                break@lab1
            }
            sliceDel()
        } while (false)
        return true
    }

    private fun r_exceptions(): Boolean {
        bra = cursor
        if (!(eqS("divano"))) {
            return false
        }
        if (cursor < limit) {
            return false
        }
        ket = cursor
        sliceFrom("divan")
        return true
    }

    override fun stem(): Boolean {
        lab0@ do {
            var v_1 = cursor
            lab1@ do {
                if (!r_exceptions()) {
                    break@lab1
                }
                break@lab0
            } while (false)
            cursor = v_1
            var v_2 = cursor
            r_prelude()
            cursor = v_2
            r_mark_regions()
            limitBackward = cursor
            cursor = limit
            var v_4 = limit - cursor
            r_attached_pronoun()
            cursor = limit - v_4
            var v_5 = limit - cursor
            lab2@ do {
                lab3@ do {
                    var v_6 = limit - cursor
                    lab4@ do {
                        if (!r_standard_suffix()) {
                            break@lab4
                        }
                        break@lab3
                    } while (false)
                    cursor = limit - v_6
                    if (!r_verb_suffix()) {
                        break@lab2
                    }
                } while (false)
            } while (false)
            cursor = limit - v_5
            var v_7 = limit - cursor
            r_vowel_suffix()
            cursor = limit - v_7
            cursor = limitBackward
            var v_8 = cursor
            r_postlude()
            cursor = v_8
        } while (false)
        return true
    }
}

internal class SpanishSnowballStemmer : SnowballProgram() {
    private companion object {
        val a_0 = arrayOf(
            Among("", -1, 6),
            Among("\u00E1", 0, 1),
            Among("\u00E9", 0, 2),
            Among("\u00ED", 0, 3),
            Among("\u00F3", 0, 4),
            Among("\u00FA", 0, 5)
        )
        val a_1 = arrayOf(
            Among("la", -1, -1),
            Among("sela", 0, -1),
            Among("le", -1, -1),
            Among("me", -1, -1),
            Among("se", -1, -1),
            Among("lo", -1, -1),
            Among("selo", 5, -1),
            Among("las", -1, -1),
            Among("selas", 7, -1),
            Among("les", -1, -1),
            Among("los", -1, -1),
            Among("selos", 10, -1),
            Among("nos", -1, -1)
        )
        val a_2 = arrayOf(
            Among("ando", -1, 6),
            Among("iendo", -1, 6),
            Among("yendo", -1, 7),
            Among("\u00E1ndo", -1, 2),
            Among("i\u00E9ndo", -1, 1),
            Among("ar", -1, 6),
            Among("er", -1, 6),
            Among("ir", -1, 6),
            Among("\u00E1r", -1, 3),
            Among("\u00E9r", -1, 4),
            Among("\u00EDr", -1, 5)
        )
        val a_3 = arrayOf(
            Among("ic", -1, -1),
            Among("ad", -1, -1),
            Among("os", -1, -1),
            Among("iv", -1, 1)
        )
        val a_4 = arrayOf(
            Among("able", -1, 1),
            Among("ible", -1, 1),
            Among("ante", -1, 1)
        )
        val a_5 = arrayOf(
            Among("ic", -1, 1),
            Among("abil", -1, 1),
            Among("iv", -1, 1)
        )
        val a_6 = arrayOf(
            Among("ica", -1, 1),
            Among("ancia", -1, 2),
            Among("encia", -1, 5),
            Among("adora", -1, 2),
            Among("osa", -1, 1),
            Among("ista", -1, 1),
            Among("iva", -1, 9),
            Among("anza", -1, 1),
            Among("log\u00EDa", -1, 3),
            Among("idad", -1, 8),
            Among("able", -1, 1),
            Among("ible", -1, 1),
            Among("ante", -1, 2),
            Among("mente", -1, 7),
            Among("amente", 13, 6),
            Among("aci\u00F3n", -1, 2),
            Among("uci\u00F3n", -1, 4),
            Among("ico", -1, 1),
            Among("ismo", -1, 1),
            Among("oso", -1, 1),
            Among("amiento", -1, 1),
            Among("imiento", -1, 1),
            Among("ivo", -1, 9),
            Among("ador", -1, 2),
            Among("icas", -1, 1),
            Among("ancias", -1, 2),
            Among("encias", -1, 5),
            Among("adoras", -1, 2),
            Among("osas", -1, 1),
            Among("istas", -1, 1),
            Among("ivas", -1, 9),
            Among("anzas", -1, 1),
            Among("log\u00EDas", -1, 3),
            Among("idades", -1, 8),
            Among("ables", -1, 1),
            Among("ibles", -1, 1),
            Among("aciones", -1, 2),
            Among("uciones", -1, 4),
            Among("adores", -1, 2),
            Among("antes", -1, 2),
            Among("icos", -1, 1),
            Among("ismos", -1, 1),
            Among("osos", -1, 1),
            Among("amientos", -1, 1),
            Among("imientos", -1, 1),
            Among("ivos", -1, 9)
        )
        val a_7 = arrayOf(
            Among("ya", -1, 1),
            Among("ye", -1, 1),
            Among("yan", -1, 1),
            Among("yen", -1, 1),
            Among("yeron", -1, 1),
            Among("yendo", -1, 1),
            Among("yo", -1, 1),
            Among("yas", -1, 1),
            Among("yes", -1, 1),
            Among("yais", -1, 1),
            Among("yamos", -1, 1),
            Among("y\u00F3", -1, 1)
        )
        val a_8 = arrayOf(
            Among("aba", -1, 2),
            Among("ada", -1, 2),
            Among("ida", -1, 2),
            Among("ara", -1, 2),
            Among("iera", -1, 2),
            Among("\u00EDa", -1, 2),
            Among("ar\u00EDa", 5, 2),
            Among("er\u00EDa", 5, 2),
            Among("ir\u00EDa", 5, 2),
            Among("ad", -1, 2),
            Among("ed", -1, 2),
            Among("id", -1, 2),
            Among("ase", -1, 2),
            Among("iese", -1, 2),
            Among("aste", -1, 2),
            Among("iste", -1, 2),
            Among("an", -1, 2),
            Among("aban", 16, 2),
            Among("aran", 16, 2),
            Among("ieran", 16, 2),
            Among("\u00EDan", 16, 2),
            Among("ar\u00EDan", 20, 2),
            Among("er\u00EDan", 20, 2),
            Among("ir\u00EDan", 20, 2),
            Among("en", -1, 1),
            Among("asen", 24, 2),
            Among("iesen", 24, 2),
            Among("aron", -1, 2),
            Among("ieron", -1, 2),
            Among("ar\u00E1n", -1, 2),
            Among("er\u00E1n", -1, 2),
            Among("ir\u00E1n", -1, 2),
            Among("ado", -1, 2),
            Among("ido", -1, 2),
            Among("ando", -1, 2),
            Among("iendo", -1, 2),
            Among("ar", -1, 2),
            Among("er", -1, 2),
            Among("ir", -1, 2),
            Among("as", -1, 2),
            Among("abas", 39, 2),
            Among("adas", 39, 2),
            Among("idas", 39, 2),
            Among("aras", 39, 2),
            Among("ieras", 39, 2),
            Among("\u00EDas", 39, 2),
            Among("ar\u00EDas", 45, 2),
            Among("er\u00EDas", 45, 2),
            Among("ir\u00EDas", 45, 2),
            Among("es", -1, 1),
            Among("ases", 49, 2),
            Among("ieses", 49, 2),
            Among("abais", -1, 2),
            Among("arais", -1, 2),
            Among("ierais", -1, 2),
            Among("\u00EDais", -1, 2),
            Among("ar\u00EDais", 55, 2),
            Among("er\u00EDais", 55, 2),
            Among("ir\u00EDais", 55, 2),
            Among("aseis", -1, 2),
            Among("ieseis", -1, 2),
            Among("asteis", -1, 2),
            Among("isteis", -1, 2),
            Among("\u00E1is", -1, 2),
            Among("\u00E9is", -1, 1),
            Among("ar\u00E9is", 64, 2),
            Among("er\u00E9is", 64, 2),
            Among("ir\u00E9is", 64, 2),
            Among("ados", -1, 2),
            Among("idos", -1, 2),
            Among("amos", -1, 2),
            Among("\u00E1bamos", 70, 2),
            Among("\u00E1ramos", 70, 2),
            Among("i\u00E9ramos", 70, 2),
            Among("\u00EDamos", 70, 2),
            Among("ar\u00EDamos", 74, 2),
            Among("er\u00EDamos", 74, 2),
            Among("ir\u00EDamos", 74, 2),
            Among("emos", -1, 1),
            Among("aremos", 78, 2),
            Among("eremos", 78, 2),
            Among("iremos", 78, 2),
            Among("\u00E1semos", 78, 2),
            Among("i\u00E9semos", 78, 2),
            Among("imos", -1, 2),
            Among("ar\u00E1s", -1, 2),
            Among("er\u00E1s", -1, 2),
            Among("ir\u00E1s", -1, 2),
            Among("\u00EDs", -1, 2),
            Among("ar\u00E1", -1, 2),
            Among("er\u00E1", -1, 2),
            Among("ir\u00E1", -1, 2),
            Among("ar\u00E9", -1, 2),
            Among("er\u00E9", -1, 2),
            Among("ir\u00E9", -1, 2),
            Among("i\u00F3", -1, 2)
        )
        val a_9 = arrayOf(
            Among("a", -1, 1),
            Among("e", -1, 2),
            Among("o", -1, 1),
            Among("os", -1, 1),
            Among("\u00E1", -1, 1),
            Among("\u00E9", -1, 2),
            Among("\u00ED", -1, 1),
            Among("\u00F3", -1, 1)
        )
        val g_v = charArrayOf(Char(17), Char(65), Char(16), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(1), Char(17), Char(4), Char(10))
    }

    private var I_p2: Int = 0
    private var I_p1: Int = 0
    private var I_pV: Int = 0

    private fun r_mark_regions(): Boolean {
        I_pV = limit
        I_p1 = limit
        I_p2 = limit
        var v_1 = cursor
        lab0@ do {
            lab1@ do {
                var v_2 = cursor
                lab2@ do {
                    if (!(inGrouping(g_v, 97, 252))) {
                        break@lab2
                    }
                    lab3@ do {
                        var v_3 = cursor
                        lab4@ do {
                            if (!(outGrouping(g_v, 97, 252))) {
                                break@lab4
                            }
                            golab5@ while (true) {
                                lab6@ do {
                                    if (!(inGrouping(g_v, 97, 252))) {
                                        break@lab6
                                    }
                                    break@golab5
                                } while (false)
                                if (cursor >= limit) {
                                    break@lab4
                                }
                                cursor++
                            }
                            break@lab3
                        } while (false)
                        cursor = v_3
                        if (!(inGrouping(g_v, 97, 252))) {
                            break@lab2
                        }
                        golab7@ while (true) {
                            lab8@ do {
                                if (!(outGrouping(g_v, 97, 252))) {
                                    break@lab8
                                }
                                break@golab7
                            } while (false)
                            if (cursor >= limit) {
                                break@lab2
                            }
                            cursor++
                        }
                    } while (false)
                    break@lab1
                } while (false)
                cursor = v_2
                if (!(outGrouping(g_v, 97, 252))) {
                    break@lab0
                }
                lab9@ do {
                    var v_6 = cursor
                    lab10@ do {
                        if (!(outGrouping(g_v, 97, 252))) {
                            break@lab10
                        }
                        golab11@ while (true) {
                            lab12@ do {
                                if (!(inGrouping(g_v, 97, 252))) {
                                    break@lab12
                                }
                                break@golab11
                            } while (false)
                            if (cursor >= limit) {
                                break@lab10
                            }
                            cursor++
                        }
                        break@lab9
                    } while (false)
                    cursor = v_6
                    if (!(inGrouping(g_v, 97, 252))) {
                        break@lab0
                    }
                    if (cursor >= limit) {
                        break@lab0
                    }
                    cursor++
                } while (false)
            } while (false)
            I_pV = cursor
        } while (false)
        cursor = v_1
        var v_8 = cursor
        lab13@ do {
            golab14@ while (true) {
                lab15@ do {
                    if (!(inGrouping(g_v, 97, 252))) {
                        break@lab15
                    }
                    break@golab14
                } while (false)
                if (cursor >= limit) {
                    break@lab13
                }
                cursor++
            }
            golab16@ while (true) {
                lab17@ do {
                    if (!(outGrouping(g_v, 97, 252))) {
                        break@lab17
                    }
                    break@golab16
                } while (false)
                if (cursor >= limit) {
                    break@lab13
                }
                cursor++
            }
            I_p1 = cursor
            golab18@ while (true) {
                lab19@ do {
                    if (!(inGrouping(g_v, 97, 252))) {
                        break@lab19
                    }
                    break@golab18
                } while (false)
                if (cursor >= limit) {
                    break@lab13
                }
                cursor++
            }
            golab20@ while (true) {
                lab21@ do {
                    if (!(outGrouping(g_v, 97, 252))) {
                        break@lab21
                    }
                    break@golab20
                } while (false)
                if (cursor >= limit) {
                    break@lab13
                }
                cursor++
            }
            I_p2 = cursor
        } while (false)
        cursor = v_8
        return true
    }

    private fun r_postlude(): Boolean {
        var among_var: Int = 0
        wloop1@ while (true) {
            var v_1 = cursor
            lab0@ do {
                bra = cursor
                among_var = findAmong(a_0)
                ket = cursor
                when (among_var) {
                    1 -> {
                        sliceFrom("a")
                    }
                    2 -> {
                        sliceFrom("e")
                    }
                    3 -> {
                        sliceFrom("i")
                    }
                    4 -> {
                        sliceFrom("o")
                    }
                    5 -> {
                        sliceFrom("u")
                    }
                    6 -> {
                        if (cursor >= limit) {
                            break@lab0
                        }
                        cursor++
                    }
                }
                continue@wloop1
            } while (false)
            cursor = v_1
            break@wloop1
        }
        return true
    }

    private fun r_RV(): Boolean {
        return I_pV <= cursor
    }

    private fun r_R1(): Boolean {
        return I_p1 <= cursor
    }

    private fun r_R2(): Boolean {
        return I_p2 <= cursor
    }

    private fun r_attached_pronoun(): Boolean {
        var among_var: Int = 0
        ket = cursor
        if (findAmongB(a_1) == 0) {
            return false
        }
        bra = cursor
        among_var = findAmongB(a_2)
        if (among_var == 0) {
            return false
        }
        if (!r_RV()) {
            return false
        }
        when (among_var) {
            1 -> {
                bra = cursor
                sliceFrom("iendo")
            }
            2 -> {
                bra = cursor
                sliceFrom("ando")
            }
            3 -> {
                bra = cursor
                sliceFrom("ar")
            }
            4 -> {
                bra = cursor
                sliceFrom("er")
            }
            5 -> {
                bra = cursor
                sliceFrom("ir")
            }
            6 -> {
                sliceDel()
            }
            7 -> {
                if (!(eqSB("u"))) {
                    return false
                }
                sliceDel()
            }
        }
        return true
    }

    private fun r_standard_suffix(): Boolean {
        var among_var: Int = 0
        ket = cursor
        among_var = findAmongB(a_6)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> {
                if (!r_R2()) {
                    return false
                }
                sliceDel()
            }
            2 -> {
                if (!r_R2()) {
                    return false
                }
                sliceDel()
                var v_1 = limit - cursor
                lab0@ do {
                    ket = cursor
                    if (!(eqSB("ic"))) {
                        cursor = limit - v_1
                        break@lab0
                    }
                    bra = cursor
                    if (!r_R2()) {
                        cursor = limit - v_1
                        break@lab0
                    }
                    sliceDel()
                } while (false)
            }
            3 -> {
                if (!r_R2()) {
                    return false
                }
                sliceFrom("log")
            }
            4 -> {
                if (!r_R2()) {
                    return false
                }
                sliceFrom("u")
            }
            5 -> {
                if (!r_R2()) {
                    return false
                }
                sliceFrom("ente")
            }
            6 -> {
                if (!r_R1()) {
                    return false
                }
                sliceDel()
                var v_2 = limit - cursor
                lab1@ do {
                    ket = cursor
                    among_var = findAmongB(a_3)
                    if (among_var == 0) {
                        cursor = limit - v_2
                        break@lab1
                    }
                    bra = cursor
                    if (!r_R2()) {
                        cursor = limit - v_2
                        break@lab1
                    }
                    sliceDel()
                    when (among_var) {
                        1 -> {
                            ket = cursor
                            if (!(eqSB("at"))) {
                                cursor = limit - v_2
                                break@lab1
                            }
                            bra = cursor
                            if (!r_R2()) {
                                cursor = limit - v_2
                                break@lab1
                            }
                            sliceDel()
                        }
                    }
                } while (false)
            }
            7 -> {
                if (!r_R2()) {
                    return false
                }
                sliceDel()
                var v_3 = limit - cursor
                lab2@ do {
                    ket = cursor
                    if (findAmongB(a_4) == 0) {
                        cursor = limit - v_3
                        break@lab2
                    }
                    bra = cursor
                    if (!r_R2()) {
                        cursor = limit - v_3
                        break@lab2
                    }
                    sliceDel()
                } while (false)
            }
            8 -> {
                if (!r_R2()) {
                    return false
                }
                sliceDel()
                var v_4 = limit - cursor
                lab3@ do {
                    ket = cursor
                    if (findAmongB(a_5) == 0) {
                        cursor = limit - v_4
                        break@lab3
                    }
                    bra = cursor
                    if (!r_R2()) {
                        cursor = limit - v_4
                        break@lab3
                    }
                    sliceDel()
                } while (false)
            }
            9 -> {
                if (!r_R2()) {
                    return false
                }
                sliceDel()
                var v_5 = limit - cursor
                lab4@ do {
                    ket = cursor
                    if (!(eqSB("at"))) {
                        cursor = limit - v_5
                        break@lab4
                    }
                    bra = cursor
                    if (!r_R2()) {
                        cursor = limit - v_5
                        break@lab4
                    }
                    sliceDel()
                } while (false)
            }
        }
        return true
    }

    private fun r_y_verb_suffix(): Boolean {
        if (cursor < I_pV) {
            return false
        }
        var v_2 = limitBackward
        limitBackward = I_pV
        ket = cursor
        if (findAmongB(a_7) == 0) {
            limitBackward = v_2
            return false
        }
        bra = cursor
        limitBackward = v_2
        if (!(eqSB("u"))) {
            return false
        }
        sliceDel()
        return true
    }

    private fun r_verb_suffix(): Boolean {
        var among_var: Int = 0
        if (cursor < I_pV) {
            return false
        }
        var v_2 = limitBackward
        limitBackward = I_pV
        ket = cursor
        among_var = findAmongB(a_8)
        if (among_var == 0) {
            limitBackward = v_2
            return false
        }
        bra = cursor
        limitBackward = v_2
        when (among_var) {
            1 -> {
                var v_3 = limit - cursor
                lab0@ do {
                    if (!(eqSB("u"))) {
                        cursor = limit - v_3
                        break@lab0
                    }
                    var v_4 = limit - cursor
                    if (!(eqSB("g"))) {
                        cursor = limit - v_3
                        break@lab0
                    }
                    cursor = limit - v_4
                } while (false)
                bra = cursor
                sliceDel()
            }
            2 -> {
                sliceDel()
            }
        }
        return true
    }

    private fun r_residual_suffix(): Boolean {
        var among_var: Int = 0
        ket = cursor
        among_var = findAmongB(a_9)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> {
                if (!r_RV()) {
                    return false
                }
                sliceDel()
            }
            2 -> {
                if (!r_RV()) {
                    return false
                }
                sliceDel()
                var v_1 = limit - cursor
                lab0@ do {
                    ket = cursor
                    if (!(eqSB("u"))) {
                        cursor = limit - v_1
                        break@lab0
                    }
                    bra = cursor
                    var v_2 = limit - cursor
                    if (!(eqSB("g"))) {
                        cursor = limit - v_1
                        break@lab0
                    }
                    cursor = limit - v_2
                    if (!r_RV()) {
                        cursor = limit - v_1
                        break@lab0
                    }
                    sliceDel()
                } while (false)
            }
        }
        return true
    }

    override fun stem(): Boolean {
        r_mark_regions()
        limitBackward = cursor
        cursor = limit
        var v_2 = limit - cursor
        r_attached_pronoun()
        cursor = limit - v_2
        var v_3 = limit - cursor
        lab0@ do {
            lab1@ do {
                var v_4 = limit - cursor
                lab2@ do {
                    if (!r_standard_suffix()) {
                        break@lab2
                    }
                    break@lab1
                } while (false)
                cursor = limit - v_4
                lab3@ do {
                    if (!r_y_verb_suffix()) {
                        break@lab3
                    }
                    break@lab1
                } while (false)
                cursor = limit - v_4
                if (!r_verb_suffix()) {
                    break@lab0
                }
            } while (false)
        } while (false)
        cursor = limit - v_3
        var v_5 = limit - cursor
        r_residual_suffix()
        cursor = limit - v_5
        cursor = limitBackward
        var v_6 = cursor
        r_postlude()
        cursor = v_6
        return true
    }
}

internal class PortugueseSnowballStemmer : SnowballProgram() {
    private companion object {
        val a_0 = arrayOf(
            Among("", -1, 3),
            Among("\u00E3", 0, 1),
            Among("\u00F5", 0, 2)
        )
        val a_1 = arrayOf(
            Among("", -1, 3),
            Among("a~", 0, 1),
            Among("o~", 0, 2)
        )
        val a_2 = arrayOf(
            Among("ic", -1, -1),
            Among("ad", -1, -1),
            Among("os", -1, -1),
            Among("iv", -1, 1)
        )
        val a_3 = arrayOf(
            Among("ante", -1, 1),
            Among("avel", -1, 1),
            Among("\u00EDvel", -1, 1)
        )
        val a_4 = arrayOf(
            Among("ic", -1, 1),
            Among("abil", -1, 1),
            Among("iv", -1, 1)
        )
        val a_5 = arrayOf(
            Among("ica", -1, 1),
            Among("\u00E2ncia", -1, 1),
            Among("\u00EAncia", -1, 4),
            Among("logia", -1, 2),
            Among("ira", -1, 9),
            Among("adora", -1, 1),
            Among("osa", -1, 1),
            Among("ista", -1, 1),
            Among("iva", -1, 8),
            Among("eza", -1, 1),
            Among("idade", -1, 7),
            Among("ante", -1, 1),
            Among("mente", -1, 6),
            Among("amente", 12, 5),
            Among("\u00E1vel", -1, 1),
            Among("\u00EDvel", -1, 1),
            Among("ico", -1, 1),
            Among("ismo", -1, 1),
            Among("oso", -1, 1),
            Among("amento", -1, 1),
            Among("imento", -1, 1),
            Among("ivo", -1, 8),
            Among("a\u00E7a~o", -1, 1),
            Among("u\u00E7a~o", -1, 3),
            Among("ador", -1, 1),
            Among("icas", -1, 1),
            Among("\u00EAncias", -1, 4),
            Among("logias", -1, 2),
            Among("iras", -1, 9),
            Among("adoras", -1, 1),
            Among("osas", -1, 1),
            Among("istas", -1, 1),
            Among("ivas", -1, 8),
            Among("ezas", -1, 1),
            Among("idades", -1, 7),
            Among("adores", -1, 1),
            Among("antes", -1, 1),
            Among("a\u00E7o~es", -1, 1),
            Among("u\u00E7o~es", -1, 3),
            Among("icos", -1, 1),
            Among("ismos", -1, 1),
            Among("osos", -1, 1),
            Among("amentos", -1, 1),
            Among("imentos", -1, 1),
            Among("ivos", -1, 8)
        )
        val a_6 = arrayOf(
            Among("ada", -1, 1),
            Among("ida", -1, 1),
            Among("ia", -1, 1),
            Among("aria", 2, 1),
            Among("eria", 2, 1),
            Among("iria", 2, 1),
            Among("ara", -1, 1),
            Among("era", -1, 1),
            Among("ira", -1, 1),
            Among("ava", -1, 1),
            Among("asse", -1, 1),
            Among("esse", -1, 1),
            Among("isse", -1, 1),
            Among("aste", -1, 1),
            Among("este", -1, 1),
            Among("iste", -1, 1),
            Among("ei", -1, 1),
            Among("arei", 16, 1),
            Among("erei", 16, 1),
            Among("irei", 16, 1),
            Among("am", -1, 1),
            Among("iam", 20, 1),
            Among("ariam", 21, 1),
            Among("eriam", 21, 1),
            Among("iriam", 21, 1),
            Among("aram", 20, 1),
            Among("eram", 20, 1),
            Among("iram", 20, 1),
            Among("avam", 20, 1),
            Among("em", -1, 1),
            Among("arem", 29, 1),
            Among("erem", 29, 1),
            Among("irem", 29, 1),
            Among("assem", 29, 1),
            Among("essem", 29, 1),
            Among("issem", 29, 1),
            Among("ado", -1, 1),
            Among("ido", -1, 1),
            Among("ando", -1, 1),
            Among("endo", -1, 1),
            Among("indo", -1, 1),
            Among("ara~o", -1, 1),
            Among("era~o", -1, 1),
            Among("ira~o", -1, 1),
            Among("ar", -1, 1),
            Among("er", -1, 1),
            Among("ir", -1, 1),
            Among("as", -1, 1),
            Among("adas", 47, 1),
            Among("idas", 47, 1),
            Among("ias", 47, 1),
            Among("arias", 50, 1),
            Among("erias", 50, 1),
            Among("irias", 50, 1),
            Among("aras", 47, 1),
            Among("eras", 47, 1),
            Among("iras", 47, 1),
            Among("avas", 47, 1),
            Among("es", -1, 1),
            Among("ardes", 58, 1),
            Among("erdes", 58, 1),
            Among("irdes", 58, 1),
            Among("ares", 58, 1),
            Among("eres", 58, 1),
            Among("ires", 58, 1),
            Among("asses", 58, 1),
            Among("esses", 58, 1),
            Among("isses", 58, 1),
            Among("astes", 58, 1),
            Among("estes", 58, 1),
            Among("istes", 58, 1),
            Among("is", -1, 1),
            Among("ais", 71, 1),
            Among("eis", 71, 1),
            Among("areis", 73, 1),
            Among("ereis", 73, 1),
            Among("ireis", 73, 1),
            Among("\u00E1reis", 73, 1),
            Among("\u00E9reis", 73, 1),
            Among("\u00EDreis", 73, 1),
            Among("\u00E1sseis", 73, 1),
            Among("\u00E9sseis", 73, 1),
            Among("\u00EDsseis", 73, 1),
            Among("\u00E1veis", 73, 1),
            Among("\u00EDeis", 73, 1),
            Among("ar\u00EDeis", 84, 1),
            Among("er\u00EDeis", 84, 1),
            Among("ir\u00EDeis", 84, 1),
            Among("ados", -1, 1),
            Among("idos", -1, 1),
            Among("amos", -1, 1),
            Among("\u00E1ramos", 90, 1),
            Among("\u00E9ramos", 90, 1),
            Among("\u00EDramos", 90, 1),
            Among("\u00E1vamos", 90, 1),
            Among("\u00EDamos", 90, 1),
            Among("ar\u00EDamos", 95, 1),
            Among("er\u00EDamos", 95, 1),
            Among("ir\u00EDamos", 95, 1),
            Among("emos", -1, 1),
            Among("aremos", 99, 1),
            Among("eremos", 99, 1),
            Among("iremos", 99, 1),
            Among("\u00E1ssemos", 99, 1),
            Among("\u00EAssemos", 99, 1),
            Among("\u00EDssemos", 99, 1),
            Among("imos", -1, 1),
            Among("armos", -1, 1),
            Among("ermos", -1, 1),
            Among("irmos", -1, 1),
            Among("\u00E1mos", -1, 1),
            Among("ar\u00E1s", -1, 1),
            Among("er\u00E1s", -1, 1),
            Among("ir\u00E1s", -1, 1),
            Among("eu", -1, 1),
            Among("iu", -1, 1),
            Among("ou", -1, 1),
            Among("ar\u00E1", -1, 1),
            Among("er\u00E1", -1, 1),
            Among("ir\u00E1", -1, 1)
        )
        val a_7 = arrayOf(
            Among("a", -1, 1),
            Among("i", -1, 1),
            Among("o", -1, 1),
            Among("os", -1, 1),
            Among("\u00E1", -1, 1),
            Among("\u00ED", -1, 1),
            Among("\u00F3", -1, 1)
        )
        val a_8 = arrayOf(
            Among("e", -1, 1),
            Among("\u00E7", -1, 2),
            Among("\u00E9", -1, 1),
            Among("\u00EA", -1, 1)
        )
        val g_v = charArrayOf(Char(17), Char(65), Char(16), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(3), Char(19), Char(12), Char(2))
    }

    private var I_p2: Int = 0
    private var I_p1: Int = 0
    private var I_pV: Int = 0

    private fun r_prelude(): Boolean {
        var among_var: Int = 0
        wloop1@ while (true) {
            var v_1 = cursor
            lab0@ do {
                bra = cursor
                among_var = findAmong(a_0)
                ket = cursor
                when (among_var) {
                    1 -> {
                        sliceFrom("a~")
                    }
                    2 -> {
                        sliceFrom("o~")
                    }
                    3 -> {
                        if (cursor >= limit) {
                            break@lab0
                        }
                        cursor++
                    }
                }
                continue@wloop1
            } while (false)
            cursor = v_1
            break@wloop1
        }
        return true
    }

    private fun r_mark_regions(): Boolean {
        I_pV = limit
        I_p1 = limit
        I_p2 = limit
        var v_1 = cursor
        lab0@ do {
            lab1@ do {
                var v_2 = cursor
                lab2@ do {
                    if (!(inGrouping(g_v, 97, 250))) {
                        break@lab2
                    }
                    lab3@ do {
                        var v_3 = cursor
                        lab4@ do {
                            if (!(outGrouping(g_v, 97, 250))) {
                                break@lab4
                            }
                            golab5@ while (true) {
                                lab6@ do {
                                    if (!(inGrouping(g_v, 97, 250))) {
                                        break@lab6
                                    }
                                    break@golab5
                                } while (false)
                                if (cursor >= limit) {
                                    break@lab4
                                }
                                cursor++
                            }
                            break@lab3
                        } while (false)
                        cursor = v_3
                        if (!(inGrouping(g_v, 97, 250))) {
                            break@lab2
                        }
                        golab7@ while (true) {
                            lab8@ do {
                                if (!(outGrouping(g_v, 97, 250))) {
                                    break@lab8
                                }
                                break@golab7
                            } while (false)
                            if (cursor >= limit) {
                                break@lab2
                            }
                            cursor++
                        }
                    } while (false)
                    break@lab1
                } while (false)
                cursor = v_2
                if (!(outGrouping(g_v, 97, 250))) {
                    break@lab0
                }
                lab9@ do {
                    var v_6 = cursor
                    lab10@ do {
                        if (!(outGrouping(g_v, 97, 250))) {
                            break@lab10
                        }
                        golab11@ while (true) {
                            lab12@ do {
                                if (!(inGrouping(g_v, 97, 250))) {
                                    break@lab12
                                }
                                break@golab11
                            } while (false)
                            if (cursor >= limit) {
                                break@lab10
                            }
                            cursor++
                        }
                        break@lab9
                    } while (false)
                    cursor = v_6
                    if (!(inGrouping(g_v, 97, 250))) {
                        break@lab0
                    }
                    if (cursor >= limit) {
                        break@lab0
                    }
                    cursor++
                } while (false)
            } while (false)
            I_pV = cursor
        } while (false)
        cursor = v_1
        var v_8 = cursor
        lab13@ do {
            golab14@ while (true) {
                lab15@ do {
                    if (!(inGrouping(g_v, 97, 250))) {
                        break@lab15
                    }
                    break@golab14
                } while (false)
                if (cursor >= limit) {
                    break@lab13
                }
                cursor++
            }
            golab16@ while (true) {
                lab17@ do {
                    if (!(outGrouping(g_v, 97, 250))) {
                        break@lab17
                    }
                    break@golab16
                } while (false)
                if (cursor >= limit) {
                    break@lab13
                }
                cursor++
            }
            I_p1 = cursor
            golab18@ while (true) {
                lab19@ do {
                    if (!(inGrouping(g_v, 97, 250))) {
                        break@lab19
                    }
                    break@golab18
                } while (false)
                if (cursor >= limit) {
                    break@lab13
                }
                cursor++
            }
            golab20@ while (true) {
                lab21@ do {
                    if (!(outGrouping(g_v, 97, 250))) {
                        break@lab21
                    }
                    break@golab20
                } while (false)
                if (cursor >= limit) {
                    break@lab13
                }
                cursor++
            }
            I_p2 = cursor
        } while (false)
        cursor = v_8
        return true
    }

    private fun r_postlude(): Boolean {
        var among_var: Int = 0
        wloop2@ while (true) {
            var v_1 = cursor
            lab0@ do {
                bra = cursor
                among_var = findAmong(a_1)
                ket = cursor
                when (among_var) {
                    1 -> {
                        sliceFrom("\u00E3")
                    }
                    2 -> {
                        sliceFrom("\u00F5")
                    }
                    3 -> {
                        if (cursor >= limit) {
                            break@lab0
                        }
                        cursor++
                    }
                }
                continue@wloop2
            } while (false)
            cursor = v_1
            break@wloop2
        }
        return true
    }

    private fun r_RV(): Boolean {
        return I_pV <= cursor
    }

    private fun r_R1(): Boolean {
        return I_p1 <= cursor
    }

    private fun r_R2(): Boolean {
        return I_p2 <= cursor
    }

    private fun r_standard_suffix(): Boolean {
        var among_var: Int = 0
        ket = cursor
        among_var = findAmongB(a_5)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> {
                if (!r_R2()) {
                    return false
                }
                sliceDel()
            }
            2 -> {
                if (!r_R2()) {
                    return false
                }
                sliceFrom("log")
            }
            3 -> {
                if (!r_R2()) {
                    return false
                }
                sliceFrom("u")
            }
            4 -> {
                if (!r_R2()) {
                    return false
                }
                sliceFrom("ente")
            }
            5 -> {
                if (!r_R1()) {
                    return false
                }
                sliceDel()
                var v_1 = limit - cursor
                lab0@ do {
                    ket = cursor
                    among_var = findAmongB(a_2)
                    if (among_var == 0) {
                        cursor = limit - v_1
                        break@lab0
                    }
                    bra = cursor
                    if (!r_R2()) {
                        cursor = limit - v_1
                        break@lab0
                    }
                    sliceDel()
                    when (among_var) {
                        1 -> {
                            ket = cursor
                            if (!(eqSB("at"))) {
                                cursor = limit - v_1
                                break@lab0
                            }
                            bra = cursor
                            if (!r_R2()) {
                                cursor = limit - v_1
                                break@lab0
                            }
                            sliceDel()
                        }
                    }
                } while (false)
            }
            6 -> {
                if (!r_R2()) {
                    return false
                }
                sliceDel()
                var v_2 = limit - cursor
                lab1@ do {
                    ket = cursor
                    if (findAmongB(a_3) == 0) {
                        cursor = limit - v_2
                        break@lab1
                    }
                    bra = cursor
                    if (!r_R2()) {
                        cursor = limit - v_2
                        break@lab1
                    }
                    sliceDel()
                } while (false)
            }
            7 -> {
                if (!r_R2()) {
                    return false
                }
                sliceDel()
                var v_3 = limit - cursor
                lab2@ do {
                    ket = cursor
                    if (findAmongB(a_4) == 0) {
                        cursor = limit - v_3
                        break@lab2
                    }
                    bra = cursor
                    if (!r_R2()) {
                        cursor = limit - v_3
                        break@lab2
                    }
                    sliceDel()
                } while (false)
            }
            8 -> {
                if (!r_R2()) {
                    return false
                }
                sliceDel()
                var v_4 = limit - cursor
                lab3@ do {
                    ket = cursor
                    if (!(eqSB("at"))) {
                        cursor = limit - v_4
                        break@lab3
                    }
                    bra = cursor
                    if (!r_R2()) {
                        cursor = limit - v_4
                        break@lab3
                    }
                    sliceDel()
                } while (false)
            }
            9 -> {
                if (!r_RV()) {
                    return false
                }
                if (!(eqSB("e"))) {
                    return false
                }
                sliceFrom("ir")
            }
        }
        return true
    }

    private fun r_verb_suffix(): Boolean {
        if (cursor < I_pV) {
            return false
        }
        var v_2 = limitBackward
        limitBackward = I_pV
        ket = cursor
        if (findAmongB(a_6) == 0) {
            limitBackward = v_2
            return false
        }
        bra = cursor
        sliceDel()
        limitBackward = v_2
        return true
    }

    private fun r_residual_suffix(): Boolean {
        ket = cursor
        if (findAmongB(a_7) == 0) {
            return false
        }
        bra = cursor
        if (!r_RV()) {
            return false
        }
        sliceDel()
        return true
    }

    private fun r_residual_form(): Boolean {
        var among_var: Int = 0
        ket = cursor
        among_var = findAmongB(a_8)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> {
                if (!r_RV()) {
                    return false
                }
                sliceDel()
                ket = cursor
                lab0@ do {
                    var v_1 = limit - cursor
                    lab1@ do {
                        if (!(eqSB("u"))) {
                            break@lab1
                        }
                        bra = cursor
                        var v_2 = limit - cursor
                        if (!(eqSB("g"))) {
                            break@lab1
                        }
                        cursor = limit - v_2
                        break@lab0
                    } while (false)
                    cursor = limit - v_1
                    if (!(eqSB("i"))) {
                        return false
                    }
                    bra = cursor
                    var v_3 = limit - cursor
                    if (!(eqSB("c"))) {
                        return false
                    }
                    cursor = limit - v_3
                } while (false)
                if (!r_RV()) {
                    return false
                }
                sliceDel()
            }
            2 -> {
                sliceFrom("c")
            }
        }
        return true
    }

    override fun stem(): Boolean {
        var v_1 = cursor
        r_prelude()
        cursor = v_1
        r_mark_regions()
        limitBackward = cursor
        cursor = limit
        var v_3 = limit - cursor
        lab0@ do {
            lab1@ do {
                var v_4 = limit - cursor
                lab2@ do {
                    var v_5 = limit - cursor
                    lab3@ do {
                        var v_6 = limit - cursor
                        lab4@ do {
                            if (!r_standard_suffix()) {
                                break@lab4
                            }
                            break@lab3
                        } while (false)
                        cursor = limit - v_6
                        if (!r_verb_suffix()) {
                            break@lab2
                        }
                    } while (false)
                    cursor = limit - v_5
                    var v_7 = limit - cursor
                    lab5@ do {
                        ket = cursor
                        if (!(eqSB("i"))) {
                            break@lab5
                        }
                        bra = cursor
                        var v_8 = limit - cursor
                        if (!(eqSB("c"))) {
                            break@lab5
                        }
                        cursor = limit - v_8
                        if (!r_RV()) {
                            break@lab5
                        }
                        sliceDel()
                    } while (false)
                    cursor = limit - v_7
                    break@lab1
                } while (false)
                cursor = limit - v_4
                if (!r_residual_suffix()) {
                    break@lab0
                }
            } while (false)
        } while (false)
        cursor = limit - v_3
        var v_9 = limit - cursor
        r_residual_form()
        cursor = limit - v_9
        cursor = limitBackward
        var v_10 = cursor
        r_postlude()
        cursor = v_10
        return true
    }
}

internal class YiddishSnowballStemmer : SnowballProgram() {
    private companion object {
        val a_0 = arrayOf(
            Among("\u05D5\u05D5", -1, 1),
            Among("\u05D5\u05D9", -1, 2),
            Among("\u05D9\u05D9", -1, 3),
            Among("\u05DA", -1, 4),
            Among("\u05DD", -1, 5),
            Among("\u05DF", -1, 6),
            Among("\u05E3", -1, 7),
            Among("\u05E5", -1, 8)
        )
        val a_1 = arrayOf(
            Among("\u05D0\u05D3\u05D5\u05E8\u05DB", -1, 1),
            Among("\u05D0\u05D4\u05D9\u05E0", -1, 1),
            Among("\u05D0\u05D4\u05E2\u05E8", -1, 1),
            Among("\u05D0\u05D4\u05F2\u05DE", -1, 1),
            Among("\u05D0\u05D5\u05DE", -1, 1),
            Among("\u05D0\u05D5\u05E0\u05D8\u05E2\u05E8", -1, 1),
            Among("\u05D0\u05D9\u05D1\u05E2\u05E8", -1, 1),
            Among("\u05D0\u05E0", -1, 1),
            Among("\u05D0\u05E0\u05D8", 7, 1),
            Among("\u05D0\u05E0\u05D8\u05E7\u05E2\u05D2\u05E0", 8, 1),
            Among("\u05D0\u05E0\u05D9\u05D3\u05E2\u05E8", 7, 1),
            Among("\u05D0\u05E4", -1, 1),
            Among("\u05D0\u05E4\u05D9\u05E8", 11, 1),
            Among("\u05D0\u05E7\u05E2\u05D2\u05E0", -1, 1),
            Among("\u05D0\u05E8\u05D0\u05E4", -1, 1),
            Among("\u05D0\u05E8\u05D5\u05DE", -1, 1),
            Among("\u05D0\u05E8\u05D5\u05E0\u05D8\u05E2\u05E8", -1, 1),
            Among("\u05D0\u05E8\u05D9\u05D1\u05E2\u05E8", -1, 1),
            Among("\u05D0\u05E8\u05F1\u05E1", -1, 1),
            Among("\u05D0\u05E8\u05F1\u05E4", -1, 1),
            Among("\u05D0\u05E8\u05F2\u05E0", -1, 1),
            Among("\u05D0\u05F0\u05E2\u05E7", -1, 1),
            Among("\u05D0\u05F1\u05E1", -1, 1),
            Among("\u05D0\u05F1\u05E4", -1, 1),
            Among("\u05D0\u05F2\u05E0", -1, 1),
            Among("\u05D1\u05D0", -1, 1),
            Among("\u05D1\u05F2", -1, 1),
            Among("\u05D3\u05D5\u05E8\u05DB", -1, 1),
            Among("\u05D3\u05E2\u05E8", -1, 1),
            Among("\u05DE\u05D9\u05D8", -1, 1),
            Among("\u05E0\u05D0\u05DB", -1, 1),
            Among("\u05E4\u05D0\u05E8", -1, 1),
            Among("\u05E4\u05D0\u05E8\u05D1\u05F2", 31, 1),
            Among("\u05E4\u05D0\u05E8\u05F1\u05E1", 31, 1),
            Among("\u05E4\u05D5\u05E0\u05D0\u05E0\u05D3\u05E2\u05E8", -1, 1),
            Among("\u05E6\u05D5", -1, 1),
            Among("\u05E6\u05D5\u05D6\u05D0\u05DE\u05E2\u05E0", 35, 1),
            Among("\u05E6\u05D5\u05E0\u05F1\u05E4", 35, 1),
            Among("\u05E6\u05D5\u05E8\u05D9\u05E7", 35, 1),
            Among("\u05E6\u05E2", -1, 1)
        )
        val a_2 = arrayOf(
            Among("\u05D3\u05D6\u05E9", -1, -1),
            Among("\u05E9\u05D8\u05E8", -1, -1),
            Among("\u05E9\u05D8\u05E9", -1, -1),
            Among("\u05E9\u05E4\u05E8", -1, -1)
        )
        val a_3 = arrayOf(
            Among("\u05E7\u05DC\u05D9\u05D1", -1, 9),
            Among("\u05E8\u05D9\u05D1", -1, 10),
            Among("\u05D8\u05E8\u05D9\u05D1", 1, 7),
            Among("\u05E9\u05E8\u05D9\u05D1", 1, 15),
            Among("\u05D4\u05F1\u05D1", -1, 23),
            Among("\u05E9\u05F0\u05D9\u05D2", -1, 12),
            Among("\u05D2\u05D0\u05E0\u05D2", -1, 1),
            Among("\u05D6\u05D5\u05E0\u05D2", -1, 18),
            Among("\u05E9\u05DC\u05D5\u05E0\u05D2", -1, 21),
            Among("\u05E6\u05F0\u05D5\u05E0\u05D2", -1, 20),
            Among("\u05D1\u05F1\u05D2", -1, 22),
            Among("\u05D1\u05D5\u05E0\u05D3", -1, 16),
            Among("\u05F0\u05D9\u05D6", -1, 6),
            Among("\u05D1\u05D9\u05D8", -1, 4),
            Among("\u05DC\u05D9\u05D8", -1, 8),
            Among("\u05DE\u05D9\u05D8", -1, 3),
            Among("\u05E9\u05E0\u05D9\u05D8", -1, 14),
            Among("\u05E0\u05D5\u05DE", -1, 2),
            Among("\u05E9\u05D8\u05D0\u05E0", -1, 25),
            Among("\u05D1\u05D9\u05E1", -1, 5),
            Among("\u05E9\u05DE\u05D9\u05E1", -1, 13),
            Among("\u05E8\u05D9\u05E1", -1, 11),
            Among("\u05D8\u05E8\u05D5\u05E0\u05E7", -1, 19),
            Among("\u05E4\u05D0\u05E8\u05DC\u05F1\u05E8", -1, 24),
            Among("\u05E9\u05F0\u05F1\u05E8", -1, 26),
            Among("\u05F0\u05D5\u05D8\u05E9", -1, 17)
        )
        val a_4 = arrayOf(
            Among("\u05D5\u05E0\u05D2", -1, 1),
            Among("\u05E1\u05D8\u05D5", -1, 1),
            Among("\u05D8", -1, 1),
            Among("\u05D1\u05E8\u05D0\u05DB\u05D8", 2, 31),
            Among("\u05E1\u05D8", 2, 1),
            Among("\u05D9\u05E1\u05D8", 4, 33),
            Among("\u05E2\u05D8", 2, 1),
            Among("\u05E9\u05D0\u05E4\u05D8", 2, 1),
            Among("\u05D4\u05F2\u05D8", 2, 1),
            Among("\u05E7\u05F2\u05D8", 2, 1),
            Among("\u05D9\u05E7\u05F2\u05D8", 9, 1),
            Among("\u05DC\u05E2\u05DB", -1, 1),
            Among("\u05E2\u05DC\u05E2\u05DB", 11, 1),
            Among("\u05D9\u05D6\u05DE", -1, 1),
            Among("\u05D9\u05DE", -1, 1),
            Among("\u05E2\u05DE", -1, 1),
            Among("\u05E2\u05E0\u05E2\u05DE", 15, 3),
            Among("\u05D8\u05E2\u05E0\u05E2\u05DE", 16, 4),
            Among("\u05E0", -1, 1),
            Among("\u05E7\u05DC\u05D9\u05D1\u05E0", 18, 14),
            Among("\u05E8\u05D9\u05D1\u05E0", 18, 15),
            Among("\u05D8\u05E8\u05D9\u05D1\u05E0", 20, 12),
            Among("\u05E9\u05E8\u05D9\u05D1\u05E0", 20, 7),
            Among("\u05D4\u05F1\u05D1\u05E0", 18, 27),
            Among("\u05E9\u05F0\u05D9\u05D2\u05E0", 18, 17),
            Among("\u05D6\u05D5\u05E0\u05D2\u05E0", 18, 22),
            Among("\u05E9\u05DC\u05D5\u05E0\u05D2\u05E0", 18, 25),
            Among("\u05E6\u05F0\u05D5\u05E0\u05D2\u05E0", 18, 24),
            Among("\u05D1\u05F1\u05D2\u05E0", 18, 26),
            Among("\u05D1\u05D5\u05E0\u05D3\u05E0", 18, 20),
            Among("\u05F0\u05D9\u05D6\u05E0", 18, 11),
            Among("\u05D8\u05E0", 18, 4),
            Among("GE\u05D1\u05D9\u05D8\u05E0", 31, 9),
            Among("GE\u05DC\u05D9\u05D8\u05E0", 31, 13),
            Among("GE\u05DE\u05D9\u05D8\u05E0", 31, 8),
            Among("\u05E9\u05E0\u05D9\u05D8\u05E0", 31, 19),
            Among("\u05E1\u05D8\u05E0", 31, 1),
            Among("\u05D9\u05E1\u05D8\u05E0", 36, 1),
            Among("\u05E2\u05D8\u05E0", 31, 1),
            Among("GE\u05D1\u05D9\u05E1\u05E0", 18, 10),
            Among("\u05E9\u05DE\u05D9\u05E1\u05E0", 18, 18),
            Among("GE\u05E8\u05D9\u05E1\u05E0", 18, 16),
            Among("\u05E2\u05E0", 18, 1),
            Among("\u05D2\u05D0\u05E0\u05D2\u05E2\u05E0", 42, 5),
            Among("\u05E2\u05DC\u05E2\u05E0", 42, 1),
            Among("\u05E0\u05D5\u05DE\u05E2\u05E0", 42, 6),
            Among("\u05D9\u05D6\u05DE\u05E2\u05E0", 42, 1),
            Among("\u05E9\u05D8\u05D0\u05E0\u05E2\u05E0", 42, 29),
            Among("\u05D8\u05E8\u05D5\u05E0\u05E7\u05E0", 18, 23),
            Among("\u05E4\u05D0\u05E8\u05DC\u05F1\u05E8\u05E0", 18, 28),
            Among("\u05E9\u05F0\u05F1\u05E8\u05E0", 18, 30),
            Among("\u05F0\u05D5\u05D8\u05E9\u05E0", 18, 21),
            Among("\u05D2\u05F2\u05E0", 18, 5),
            Among("\u05E1", -1, 1),
            Among("\u05D8\u05E1", 53, 4),
            Among("\u05E2\u05D8\u05E1", 54, 1),
            Among("\u05E0\u05E1", 53, 1),
            Among("\u05D8\u05E0\u05E1", 56, 4),
            Among("\u05E2\u05E0\u05E1", 56, 3),
            Among("\u05E2\u05E1", 53, 1),
            Among("\u05D9\u05E2\u05E1", 59, 2),
            Among("\u05E2\u05DC\u05E2\u05E1", 59, 1),
            Among("\u05E2\u05E8\u05E1", 53, 1),
            Among("\u05E2\u05E0\u05E2\u05E8\u05E1", 62, 1),
            Among("\u05E2", -1, 1),
            Among("\u05D8\u05E2", 64, 4),
            Among("\u05E1\u05D8\u05E2", 65, 1),
            Among("\u05E2\u05D8\u05E2", 65, 1),
            Among("\u05D9\u05E2", 64, -1),
            Among("\u05E2\u05DC\u05E2", 64, 1),
            Among("\u05E2\u05E0\u05E2", 64, 3),
            Among("\u05D8\u05E2\u05E0\u05E2", 70, 4),
            Among("\u05E2\u05E8", -1, 1),
            Among("\u05D8\u05E2\u05E8", 72, 4),
            Among("\u05E1\u05D8\u05E2\u05E8", 73, 1),
            Among("\u05E2\u05D8\u05E2\u05E8", 73, 1),
            Among("\u05E2\u05E0\u05E2\u05E8", 72, 3),
            Among("\u05D8\u05E2\u05E0\u05E2\u05E8", 76, 4),
            Among("\u05D5\u05EA", -1, 32)
        )
        val a_5 = arrayOf(
            Among("\u05D5\u05E0\u05D2", -1, 1),
            Among("\u05E9\u05D0\u05E4\u05D8", -1, 1),
            Among("\u05D4\u05F2\u05D8", -1, 1),
            Among("\u05E7\u05F2\u05D8", -1, 1),
            Among("\u05D9\u05E7\u05F2\u05D8", 3, 1),
            Among("\u05DC", -1, 2)
        )
        val a_6 = arrayOf(
            Among("\u05D9\u05D2", -1, 1),
            Among("\u05D9\u05E7", -1, 1),
            Among("\u05D3\u05D9\u05E7", 1, 1),
            Among("\u05E0\u05D3\u05D9\u05E7", 2, 1),
            Among("\u05E2\u05E0\u05D3\u05D9\u05E7", 3, 1),
            Among("\u05D1\u05DC\u05D9\u05E7", 1, -1),
            Among("\u05D2\u05DC\u05D9\u05E7", 1, -1),
            Among("\u05E0\u05D9\u05E7", 1, 1),
            Among("\u05D9\u05E9", -1, 1)
        )
        val g_niked = charArrayOf(Char(255), Char(155), Char(6))
        val g_vowel = charArrayOf(Char(33), Char(2), Char(4), Char(0), Char(6))
        val g_consonant = charArrayOf(Char(239), Char(254), Char(253), Char(131))
    }

    private var I_x: Int = 0
    private var I_p1: Int = 0

    private fun r_prelude(): Boolean {
        var among_var: Int = 0
        var v_1 = cursor
        lab0@ do {
            wloop1@ while (true) {
                var v_2 = cursor
                lab1@ do {
                    golab2@ while (true) {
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
                                    run {
                                        var v_4 = cursor
                                        lab4@ do {
                                            if (!(eqS("\u05BC"))) {
                                                break@lab4
                                            }
                                            break@lab3
                                        } while (false)
                                        cursor = v_4
                                    }
                                    sliceFrom("\u05F0")
                                }
                                2 -> {
                                    run {
                                        var v_5 = cursor
                                        lab5@ do {
                                            if (!(eqS("\u05B4"))) {
                                                break@lab5
                                            }
                                            break@lab3
                                        } while (false)
                                        cursor = v_5
                                    }
                                    sliceFrom("\u05F1")
                                }
                                3 -> {
                                    run {
                                        var v_6 = cursor
                                        lab6@ do {
                                            if (!(eqS("\u05B4"))) {
                                                break@lab6
                                            }
                                            break@lab3
                                        } while (false)
                                        cursor = v_6
                                    }
                                    sliceFrom("\u05F2")
                                }
                                4 -> {
                                    sliceFrom("\u05DB")
                                }
                                5 -> {
                                    sliceFrom("\u05DE")
                                }
                                6 -> {
                                    sliceFrom("\u05E0")
                                }
                                7 -> {
                                    sliceFrom("\u05E4")
                                }
                                8 -> {
                                    sliceFrom("\u05E6")
                                }
                            }
                            cursor = v_3
                            break@golab2
                        } while (false)
                        cursor = v_3
                        if (cursor >= limit) {
                            break@lab1
                        }
                        cursor++
                    }
                    continue@wloop1
                } while (false)
                cursor = v_2
                break@wloop1
            }
        } while (false)
        cursor = v_1
        var v_7 = cursor
        lab7@ do {
            wloop2@ while (true) {
                var v_8 = cursor
                lab8@ do {
                    golab9@ while (true) {
                        var v_9 = cursor
                        lab10@ do {
                            bra = cursor
                            if (!(inGrouping(g_niked, 1456, 1474))) {
                                break@lab10
                            }
                            ket = cursor
                            sliceDel()
                            cursor = v_9
                            break@golab9
                        } while (false)
                        cursor = v_9
                        if (cursor >= limit) {
                            break@lab8
                        }
                        cursor++
                    }
                    continue@wloop2
                } while (false)
                cursor = v_8
                break@wloop2
            }
        } while (false)
        cursor = v_7
        return true
    }

    private fun r_mark_regions(): Boolean {
        I_p1 = limit
        var v_1 = cursor
        lab0@ do {
            bra = cursor
            if (!(eqS("\u05D2\u05E2"))) {
                cursor = v_1
                break@lab0
            }
            ket = cursor
            run {
                var v_2 = cursor
                lab1@ do {
                    lab2@ do {
                        var v_3 = cursor
                        lab3@ do {
                            if (!(eqS("\u05DC\u05D8"))) {
                                break@lab3
                            }
                            break@lab2
                        } while (false)
                        cursor = v_3
                        if (!(eqS("\u05D1\u05E0"))) {
                            break@lab1
                        }
                    } while (false)
                    cursor = v_1
                    break@lab0
                } while (false)
                cursor = v_2
            }
            sliceFrom("GE")
        } while (false)
        var v_4 = cursor
        lab4@ do {
            if (findAmong(a_1) == 0) {
                cursor = v_4
                break@lab4
            }
            lab5@ do {
                var v_5 = cursor
                lab6@ do {
                    var v_6 = cursor
                    lab7@ do {
                        var v_7 = cursor
                        lab8@ do {
                            if (!(eqS("\u05E6\u05D5\u05D2\u05E0"))) {
                                break@lab8
                            }
                            break@lab7
                        } while (false)
                        cursor = v_7
                        lab9@ do {
                            if (!(eqS("\u05E6\u05D5\u05E7\u05D8"))) {
                                break@lab9
                            }
                            break@lab7
                        } while (false)
                        cursor = v_7
                        if (!(eqS("\u05E6\u05D5\u05E7\u05E0"))) {
                            break@lab6
                        }
                    } while (false)
                    if (cursor < limit) {
                        break@lab6
                    }
                    cursor = v_6
                    break@lab5
                } while (false)
                cursor = v_5
                lab10@ do {
                    var v_8 = cursor
                    if (!(eqS("\u05D2\u05E2\u05D1\u05E0"))) {
                        break@lab10
                    }
                    cursor = v_8
                    break@lab5
                } while (false)
                cursor = v_5
                lab11@ do {
                    bra = cursor
                    if (!(eqS("\u05D2\u05E2"))) {
                        break@lab11
                    }
                    ket = cursor
                    sliceFrom("GE")
                    break@lab5
                } while (false)
                cursor = v_5
                bra = cursor
                if (!(eqS("\u05E6\u05D5"))) {
                    cursor = v_4
                    break@lab4
                }
                ket = cursor
                sliceFrom("TSU")
            } while (false)
        } while (false)
        var v_9 = cursor
        run {
            var c = cursor + 3
            if (c > limit) {
                return false
            }
            cursor = c
        }
        I_x = cursor
        cursor = v_9
        var v_10 = cursor
        lab12@ do {
            if (findAmong(a_2) == 0) {
                cursor = v_10
                break@lab12
            }
        } while (false)
        run {
            var v_11 = cursor
            lab13@ do {
                if (!(inGrouping(g_consonant, 1489, 1520))) {
                    break@lab13
                }
                if (!(inGrouping(g_consonant, 1489, 1520))) {
                    break@lab13
                }
                if (!(inGrouping(g_consonant, 1489, 1520))) {
                    break@lab13
                }
                I_p1 = cursor
                return false
            } while (false)
            cursor = v_11
        }
        golab14@ while (true) {
            var v_12 = cursor
            lab15@ do {
                if (!(inGrouping(g_vowel, 1488, 1522))) {
                    break@lab15
                }
                cursor = v_12
                break@golab14
            } while (false)
            cursor = v_12
            if (cursor >= limit) {
                return false
            }
            cursor++
        }
        wloop3@ while (true) {
            lab16@ do {
                if (!(inGrouping(g_vowel, 1488, 1522))) {
                    break@lab16
                }
                continue@wloop3
            } while (false)
            break@wloop3
        }
        I_p1 = cursor
        lab17@ do {
            if (I_p1 >= I_x) {
                break@lab17
            }
            I_p1 = I_x
        } while (false)
        return true
    }

    private fun r_R1(): Boolean {
        return I_p1 <= cursor
    }

    private fun r_R1plus3(): Boolean {
        return I_p1 <= (cursor + 3)
    }

    private fun r_standard_suffix(): Boolean {
        var among_var: Int = 0
        var v_1 = limit - cursor
        lab0@ do {
            ket = cursor
            among_var = findAmongB(a_4)
            if (among_var == 0) {
                break@lab0
            }
            bra = cursor
            when (among_var) {
                1 -> {
                    if (!r_R1()) {
                        break@lab0
                    }
                    sliceDel()
                }
                2 -> {
                    if (!r_R1()) {
                        break@lab0
                    }
                    sliceFrom("\u05D9\u05E2")
                }
                3 -> {
                    if (!r_R1()) {
                        break@lab0
                    }
                    sliceDel()
                    ket = cursor
                    among_var = findAmongB(a_3)
                    if (among_var == 0) {
                        break@lab0
                    }
                    bra = cursor
                    when (among_var) {
                        1 -> {
                            sliceFrom("\u05D2\u05F2")
                        }
                        2 -> {
                            sliceFrom("\u05E0\u05E2\u05DE")
                        }
                        3 -> {
                            sliceFrom("\u05DE\u05F2\u05D3")
                        }
                        4 -> {
                            sliceFrom("\u05D1\u05F2\u05D8")
                        }
                        5 -> {
                            sliceFrom("\u05D1\u05F2\u05E1")
                        }
                        6 -> {
                            sliceFrom("\u05F0\u05F2\u05D6")
                        }
                        7 -> {
                            sliceFrom("\u05D8\u05E8\u05F2\u05D1")
                        }
                        8 -> {
                            sliceFrom("\u05DC\u05F2\u05D8")
                        }
                        9 -> {
                            sliceFrom("\u05E7\u05DC\u05F2\u05D1")
                        }
                        10 -> {
                            sliceFrom("\u05E8\u05F2\u05D1")
                        }
                        11 -> {
                            sliceFrom("\u05E8\u05F2\u05E1")
                        }
                        12 -> {
                            sliceFrom("\u05E9\u05F0\u05F2\u05D2")
                        }
                        13 -> {
                            sliceFrom("\u05E9\u05DE\u05F2\u05E1")
                        }
                        14 -> {
                            sliceFrom("\u05E9\u05E0\u05F2\u05D3")
                        }
                        15 -> {
                            sliceFrom("\u05E9\u05E8\u05F2\u05D1")
                        }
                        16 -> {
                            sliceFrom("\u05D1\u05D9\u05E0\u05D3")
                        }
                        17 -> {
                            sliceFrom("\u05F0\u05D9\u05D8\u05E9")
                        }
                        18 -> {
                            sliceFrom("\u05D6\u05D9\u05E0\u05D2")
                        }
                        19 -> {
                            sliceFrom("\u05D8\u05E8\u05D9\u05E0\u05E7")
                        }
                        20 -> {
                            sliceFrom("\u05E6\u05F0\u05D9\u05E0\u05D2")
                        }
                        21 -> {
                            sliceFrom("\u05E9\u05DC\u05D9\u05E0\u05D2")
                        }
                        22 -> {
                            sliceFrom("\u05D1\u05F2\u05D2")
                        }
                        23 -> {
                            sliceFrom("\u05D4\u05F2\u05D1")
                        }
                        24 -> {
                            sliceFrom("\u05E4\u05D0\u05E8\u05DC\u05D9\u05E8")
                        }
                        25 -> {
                            sliceFrom("\u05E9\u05D8\u05F2")
                        }
                        26 -> {
                            sliceFrom("\u05E9\u05F0\u05E2\u05E8")
                        }
                    }
                }
                4 -> {
                    lab1@ do {
                        var v_2 = limit - cursor
                        lab2@ do {
                            if (!r_R1()) {
                                break@lab2
                            }
                            sliceDel()
                            break@lab1
                        } while (false)
                        cursor = limit - v_2
                        sliceFrom("\u05D8")
                    } while (false)
                    ket = cursor
                    if (!(eqSB("\u05D1\u05E8\u05D0\u05DB"))) {
                        break@lab0
                    }
                    var v_3 = limit - cursor
                    lab3@ do {
                        if (!(eqSB("\u05D2\u05E2"))) {
                            cursor = limit - v_3
                            break@lab3
                        }
                    } while (false)
                    bra = cursor
                    sliceFrom("\u05D1\u05E8\u05E2\u05E0\u05D2")
                }
                5 -> {
                    sliceFrom("\u05D2\u05F2")
                }
                6 -> {
                    sliceFrom("\u05E0\u05E2\u05DE")
                }
                7 -> {
                    sliceFrom("\u05E9\u05E8\u05F2\u05D1")
                }
                8 -> {
                    sliceFrom("\u05DE\u05F2\u05D3")
                }
                9 -> {
                    sliceFrom("\u05D1\u05F2\u05D8")
                }
                10 -> {
                    sliceFrom("\u05D1\u05F2\u05E1")
                }
                11 -> {
                    sliceFrom("\u05F0\u05F2\u05D6")
                }
                12 -> {
                    sliceFrom("\u05D8\u05E8\u05F2\u05D1")
                }
                13 -> {
                    sliceFrom("\u05DC\u05F2\u05D8")
                }
                14 -> {
                    sliceFrom("\u05E7\u05DC\u05F2\u05D1")
                }
                15 -> {
                    sliceFrom("\u05E8\u05F2\u05D1")
                }
                16 -> {
                    sliceFrom("\u05E8\u05F2\u05E1")
                }
                17 -> {
                    sliceFrom("\u05E9\u05F0\u05F2\u05D2")
                }
                18 -> {
                    sliceFrom("\u05E9\u05DE\u05F2\u05E1")
                }
                19 -> {
                    sliceFrom("\u05E9\u05E0\u05F2\u05D3")
                }
                20 -> {
                    sliceFrom("\u05D1\u05D9\u05E0\u05D3")
                }
                21 -> {
                    sliceFrom("\u05F0\u05D9\u05D8\u05E9")
                }
                22 -> {
                    sliceFrom("\u05D6\u05D9\u05E0\u05D2")
                }
                23 -> {
                    sliceFrom("\u05D8\u05E8\u05D9\u05E0\u05E7")
                }
                24 -> {
                    sliceFrom("\u05E6\u05F0\u05D9\u05E0\u05D2")
                }
                25 -> {
                    sliceFrom("\u05E9\u05DC\u05D9\u05E0\u05D2")
                }
                26 -> {
                    sliceFrom("\u05D1\u05F2\u05D2")
                }
                27 -> {
                    sliceFrom("\u05D4\u05F2\u05D1")
                }
                28 -> {
                    sliceFrom("\u05E4\u05D0\u05E8\u05DC\u05D9\u05E8")
                }
                29 -> {
                    sliceFrom("\u05E9\u05D8\u05F2")
                }
                30 -> {
                    sliceFrom("\u05E9\u05F0\u05E2\u05E8")
                }
                31 -> {
                    sliceFrom("\u05D1\u05E8\u05E2\u05E0\u05D2")
                }
                32 -> {
                    if (!r_R1()) {
                        break@lab0
                    }
                    sliceFrom("\u05D4")
                }
                33 -> {
                    lab4@ do {
                        var v_4 = limit - cursor
                        lab5@ do {
                            lab6@ do {
                                var v_5 = limit - cursor
                                lab7@ do {
                                    if (!(eqSB("\u05D2"))) {
                                        break@lab7
                                    }
                                    break@lab6
                                } while (false)
                                cursor = limit - v_5
                                if (!(eqSB("\u05E9"))) {
                                    break@lab5
                                }
                            } while (false)
                            var v_6 = limit - cursor
                            lab8@ do {
                                if (!r_R1plus3()) {
                                    cursor = limit - v_6
                                    break@lab8
                                }
                                sliceFrom("\u05D9\u05E1")
                            } while (false)
                            break@lab4
                        } while (false)
                        cursor = limit - v_4
                        if (!r_R1()) {
                            break@lab0
                        }
                        sliceDel()
                    } while (false)
                }
            }
        } while (false)
        cursor = limit - v_1
        var v_7 = limit - cursor
        lab9@ do {
            ket = cursor
            among_var = findAmongB(a_5)
            if (among_var == 0) {
                break@lab9
            }
            bra = cursor
            when (among_var) {
                1 -> {
                    if (!r_R1()) {
                        break@lab9
                    }
                    sliceDel()
                }
                2 -> {
                    if (!r_R1()) {
                        break@lab9
                    }
                    if (!(inGroupingB(g_consonant, 1489, 1520))) {
                        break@lab9
                    }
                    sliceDel()
                }
            }
        } while (false)
        cursor = limit - v_7
        var v_8 = limit - cursor
        lab10@ do {
            ket = cursor
            among_var = findAmongB(a_6)
            if (among_var == 0) {
                break@lab10
            }
            bra = cursor
            when (among_var) {
                1 -> {
                    if (!r_R1()) {
                        break@lab10
                    }
                    sliceDel()
                }
            }
        } while (false)
        cursor = limit - v_8
        var v_9 = limit - cursor
        lab11@ do {
            wloop4@ while (true) {
                var v_10 = limit - cursor
                lab12@ do {
                    golab13@ while (true) {
                        var v_11 = limit - cursor
                        lab14@ do {
                            ket = cursor
                            lab15@ do {
                                var v_12 = limit - cursor
                                lab16@ do {
                                    if (!(eqSB("GE"))) {
                                        break@lab16
                                    }
                                    break@lab15
                                } while (false)
                                cursor = limit - v_12
                                if (!(eqSB("TSU"))) {
                                    break@lab14
                                }
                            } while (false)
                            bra = cursor
                            sliceDel()
                            cursor = limit - v_11
                            break@golab13
                        } while (false)
                        cursor = limit - v_11
                        if (cursor <= limitBackward) {
                            break@lab12
                        }
                        cursor--
                    }
                    continue@wloop4
                } while (false)
                cursor = limit - v_10
                break@wloop4
            }
        } while (false)
        cursor = limit - v_9
        return true
    }

    override fun stem(): Boolean {
        r_prelude()
        var v_2 = cursor
        r_mark_regions()
        cursor = v_2
        limitBackward = cursor
        cursor = limit
        r_standard_suffix()
        cursor = limitBackward
        return true
    }
}
