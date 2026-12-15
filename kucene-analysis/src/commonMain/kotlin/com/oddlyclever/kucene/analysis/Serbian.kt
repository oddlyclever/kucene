package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Serbian stop words matching Apache Lucene's `SerbianAnalyzer.getDefaultStopSet()`.
 */
public val SerbianStopWords: Set<String> = setOf(
    "i", "ili", "a", "ali", "pa", "biti", "ne", "jesam", "sam", "jesi", "si", "je", "jesmo", "smo",
    "jeste", "ste", "jesu", "su", "nijesam", "nisam", "nijesi", "nisi", "nije", "nijesmo", "nismo",
    "nijeste", "niste", "nijesu", "nisu", "budem", "budeš", "bude", "budemo", "budete", "budu",
    "budes", "bih", "bi", "bismo", "biste", "biše", "bise", "bio", "bili", "budimo", "budite",
    "bila", "bilo", "bile", "ću", "ćeš", "će", "ćemo", "ćete", "neću", "nećeš", "neće", "nećemo",
    "nećete", "cu", "ces", "ce", "cemo", "cete", "necu", "neces", "nece", "necemo", "necete",
    "mogu", "možeš", "može", "možemo", "možete", "mozes", "moze", "mozemo", "mozete", "и", "или",
    "а", "али", "па", "бити", "не", "јесам", "сам", "јеси", "си", "је", "јесмо", "смо", "јесте",
    "сте", "јесу", "су", "нијесам", "нисам", "нијеси", "ниси", "није", "нијесмо", "нисмо",
    "нијесте", "нисте", "нијесу", "нису", "будем", "будеш", "буде", "будемо", "будете", "буду",
    "будес", "бих", "би", "бисмо", "бисте", "бише", "бисе", "био", "били", "будимо", "будите",
    "била", "било", "биле", "ћу", "ћеш", "ће", "ћемо", "ћете", "нећу", "нећеш", "неће", "нећемо",
    "нећете", "цу", "цес", "це", "цемо", "цете", "нецу", "нецес", "неце", "нецемо", "нецете",
    "могу", "можеш", "може", "можемо", "можете", "мозес", "мозе", "моземо", "мозете",
)

internal class SerbianSnowballStemmer : SnowballProgram() {
    private var iP1 = 0
    private var bNoDiacritics = false

    private fun cyrToLat(): Boolean {
        var among_var = 0
        var v_1 = cursor
        lab0@ do {
            loop0@ while (true) {
                var v_2 = cursor
                lab1@ do {
                    golab2@ while (true) {
                        var v_3 = cursor
                        lab3@ do {
                            bra = cursor
                            among_var = findAmong(A_0)
                            if (among_var == 0) {
                                break@lab3
                            }
                            ket = cursor
                            when (among_var) {
                                1 -> sliceFrom("a")
                                2 -> sliceFrom("b")
                                3 -> sliceFrom("v")
                                4 -> sliceFrom("g")
                                5 -> sliceFrom("d")
                                6 -> sliceFrom("\u0111")
                                7 -> sliceFrom("e")
                                8 -> sliceFrom("\u017E")
                                9 -> sliceFrom("z")
                                10 -> sliceFrom("i")
                                11 -> sliceFrom("j")
                                12 -> sliceFrom("k")
                                13 -> sliceFrom("l")
                                14 -> sliceFrom("lj")
                                15 -> sliceFrom("m")
                                16 -> sliceFrom("n")
                                17 -> sliceFrom("nj")
                                18 -> sliceFrom("o")
                                19 -> sliceFrom("p")
                                20 -> sliceFrom("r")
                                21 -> sliceFrom("s")
                                22 -> sliceFrom("t")
                                23 -> sliceFrom("\u0107")
                                24 -> sliceFrom("u")
                                25 -> sliceFrom("f")
                                26 -> sliceFrom("h")
                                27 -> sliceFrom("c")
                                28 -> sliceFrom("\u010D")
                                29 -> sliceFrom("d\u017E")
                                30 -> sliceFrom("\u0161")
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
                    continue@loop0
                } while (false)
                cursor = v_2
                break@loop0
            }
        } while (false)
        cursor = v_1
        return true
    }

    private fun prelude(): Boolean {
        var v_1 = cursor
        lab0@ do {
            loop0@ while (true) {
                var v_2 = cursor
                lab1@ do {
                    golab2@ while (true) {
                        var v_3 = cursor
                        lab3@ do {
                            if (!(inGrouping(G_CA, 98, 382))) {
                                break@lab3
                            }
                            bra = cursor
                            if (!(eqS("ije"))) {
                                break@lab3
                            }
                            ket = cursor
                            if (!(inGrouping(G_CA, 98, 382))) {
                                break@lab3
                            }
                            sliceFrom("e")
                            cursor = v_3
                            break@golab2
                        } while (false)
                        cursor = v_3
                        if (cursor >= limit) {
                            break@lab1
                        }
                        cursor++
                    }
                    continue@loop0
                } while (false)
                cursor = v_2
                break@loop0
            }
        } while (false)
        cursor = v_1
        var v_4 = cursor
        lab4@ do {
            loop1@ while (true) {
                var v_5 = cursor
                lab5@ do {
                    golab6@ while (true) {
                        var v_6 = cursor
                        lab7@ do {
                            if (!(inGrouping(G_CA, 98, 382))) {
                                break@lab7
                            }
                            bra = cursor
                            if (!(eqS("je"))) {
                                break@lab7
                            }
                            ket = cursor
                            if (!(inGrouping(G_CA, 98, 382))) {
                                break@lab7
                            }
                            sliceFrom("e")
                            cursor = v_6
                            break@golab6
                        } while (false)
                        cursor = v_6
                        if (cursor >= limit) {
                            break@lab5
                        }
                        cursor++
                    }
                    continue@loop1
                } while (false)
                cursor = v_5
                break@loop1
            }
        } while (false)
        cursor = v_4
        var v_7 = cursor
        lab8@ do {
            loop2@ while (true) {
                var v_8 = cursor
                lab9@ do {
                    golab10@ while (true) {
                        var v_9 = cursor
                        lab11@ do {
                            bra = cursor
                            if (!(eqS("dj"))) {
                                break@lab11
                            }
                            ket = cursor
                            sliceFrom("\u0111")
                            cursor = v_9
                            break@golab10
                        } while (false)
                        cursor = v_9
                        if (cursor >= limit) {
                            break@lab9
                        }
                        cursor++
                    }
                    continue@loop2
                } while (false)
                cursor = v_8
                break@loop2
            }
        } while (false)
        cursor = v_7
        return true
    }

    private fun markRegions(): Boolean {
        bNoDiacritics = true
        var v_1 = cursor
        lab0@ do {
            golab1@ while (true) {
                lab2@ do {
                    if (!(inGrouping(G_SA, 263, 382))) {
                        break@lab2
                    }
                    break@golab1
                } while (false)
                if (cursor >= limit) {
                    break@lab0
                }
                cursor++
            }
            bNoDiacritics = false
        } while (false)
        cursor = v_1
        iP1 = limit
        var v_3 = cursor
        lab3@ do {
            golab4@ while (true) {
                lab5@ do {
                    if (!(inGrouping(G_V, 97, 117))) {
                        break@lab5
                    }
                    break@golab4
                } while (false)
                if (cursor >= limit) {
                    break@lab3
                }
                cursor++
            }
            iP1 = cursor
            if (iP1 >= 2) {
                break@lab3
            }
            golab6@ while (true) {
                lab7@ do {
                    if (!(outGrouping(G_V, 97, 117))) {
                        break@lab7
                    }
                    break@golab6
                } while (false)
                if (cursor >= limit) {
                    break@lab3
                }
                cursor++
            }
            iP1 = cursor
        } while (false)
        cursor = v_3
        var v_6 = cursor
        lab8@ do {
            golab9@ while (true) {
                lab10@ do {
                    if (!(eqS("r"))) {
                        break@lab10
                    }
                    break@golab9
                } while (false)
                if (cursor >= limit) {
                    break@lab8
                }
                cursor++
            }
            lab11@ do {
                var v_8 = cursor
                lab12@ do {
                    if (cursor < 2) {
                        break@lab12
                    }
                    break@lab11
                } while (false)
                cursor = v_8
                golab13@ while (true) {
                    lab14@ do {
                        if (!(outGrouping(G_RG, 114, 114))) {
                            break@lab14
                        }
                        break@golab13
                    } while (false)
                    if (cursor >= limit) {
                        break@lab8
                    }
                    cursor++
                }
            } while (false)
            if ((iP1 - cursor) <= 1) {
                break@lab8
            }
            iP1 = cursor
        } while (false)
        cursor = v_6
        return true
    }

    private fun R1(): Boolean {
        return iP1 <= cursor
    }

    private fun Step1(): Boolean {
        var among_var = 0
        ket = cursor
        among_var = findAmongB(A_1)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> sliceFrom("loga")
            2 -> sliceFrom("peh")
            3 -> sliceFrom("vojka")
            4 -> sliceFrom("bojka")
            5 -> sliceFrom("jak")
            6 -> sliceFrom("\u010Dajni")
            7 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("cajni")
            }
            8 -> sliceFrom("erni")
            9 -> sliceFrom("larni")
            10 -> sliceFrom("esni")
            11 -> sliceFrom("anjca")
            12 -> sliceFrom("ajca")
            13 -> sliceFrom("ljca")
            14 -> sliceFrom("ejca")
            15 -> sliceFrom("ojca")
            16 -> sliceFrom("ajka")
            17 -> sliceFrom("ojka")
            18 -> sliceFrom("\u0161ca")
            19 -> sliceFrom("ing")
            20 -> sliceFrom("tvenik")
            21 -> sliceFrom("tetika")
            22 -> sliceFrom("nstva")
            23 -> sliceFrom("nik")
            24 -> sliceFrom("tik")
            25 -> sliceFrom("zik")
            26 -> sliceFrom("snik")
            27 -> sliceFrom("kusi")
            28 -> sliceFrom("kusni")
            29 -> sliceFrom("kustva")
            30 -> sliceFrom("du\u0161ni")
            31 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("dusni")
            }
            32 -> sliceFrom("antni")
            33 -> sliceFrom("bilni")
            34 -> sliceFrom("tilni")
            35 -> sliceFrom("avilni")
            36 -> sliceFrom("silni")
            37 -> sliceFrom("gilni")
            38 -> sliceFrom("rilni")
            39 -> sliceFrom("nilni")
            40 -> sliceFrom("alni")
            41 -> sliceFrom("ozni")
            42 -> sliceFrom("ravi")
            43 -> sliceFrom("stavni")
            44 -> sliceFrom("pravni")
            45 -> sliceFrom("tivni")
            46 -> sliceFrom("sivni")
            47 -> sliceFrom("atni")
            48 -> sliceFrom("enta")
            49 -> sliceFrom("tetni")
            50 -> sliceFrom("pletni")
            51 -> sliceFrom("\u0161avi")
            52 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("savi")
            }
            53 -> sliceFrom("anta")
            54 -> sliceFrom("a\u010Dka")
            55 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("acka")
            }
            56 -> sliceFrom("u\u0161ka")
            57 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("uska")
            }
            58 -> sliceFrom("atka")
            59 -> sliceFrom("etka")
            60 -> sliceFrom("itka")
            61 -> sliceFrom("otka")
            62 -> sliceFrom("utka")
            63 -> sliceFrom("eskna")
            64 -> sliceFrom("ti\u010Dni")
            65 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("ticni")
            }
            66 -> sliceFrom("ojska")
            67 -> sliceFrom("esma")
            68 -> sliceFrom("metra")
            69 -> sliceFrom("centra")
            70 -> sliceFrom("istra")
            71 -> sliceFrom("osti")
            72 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("osti")
            }
            73 -> sliceFrom("dba")
            74 -> sliceFrom("\u010Dka")
            75 -> sliceFrom("mca")
            76 -> sliceFrom("nca")
            77 -> sliceFrom("voljni")
            78 -> sliceFrom("anki")
            79 -> sliceFrom("vca")
            80 -> sliceFrom("sca")
            81 -> sliceFrom("rca")
            82 -> sliceFrom("alca")
            83 -> sliceFrom("elca")
            84 -> sliceFrom("olca")
            85 -> sliceFrom("njca")
            86 -> sliceFrom("ekta")
            87 -> sliceFrom("izma")
            88 -> sliceFrom("jebi")
            89 -> sliceFrom("baci")
            90 -> sliceFrom("a\u0161ni")
            91 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("asni")
            }
        }
        return true
    }

    private fun Step2(): Boolean {
        var among_var = 0
        ket = cursor
        among_var = findAmongB(A_2)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        if (!R1()) {
            return false
        }
        when (among_var) {
            1 -> sliceFrom("sk")
            2 -> sliceFrom("\u0161k")
            3 -> sliceFrom("stv")
            4 -> sliceFrom("\u0161tv")
            5 -> sliceFrom("tanij")
            6 -> sliceFrom("manij")
            7 -> sliceFrom("panij")
            8 -> sliceFrom("ranij")
            9 -> sliceFrom("ganij")
            10 -> sliceFrom("an")
            11 -> sliceFrom("in")
            12 -> sliceFrom("on")
            13 -> sliceFrom("n")
            14 -> sliceFrom("a\u0107")
            15 -> sliceFrom("e\u0107")
            16 -> sliceFrom("u\u0107")
            17 -> sliceFrom("ugov")
            18 -> sliceFrom("ug")
            19 -> sliceFrom("log")
            20 -> sliceFrom("g")
            21 -> sliceFrom("rari")
            22 -> sliceFrom("oti")
            23 -> sliceFrom("si")
            24 -> sliceFrom("li")
            25 -> sliceFrom("uj")
            26 -> sliceFrom("caj")
            27 -> sliceFrom("\u010Daj")
            28 -> sliceFrom("\u0107aj")
            29 -> sliceFrom("\u0111aj")
            30 -> sliceFrom("laj")
            31 -> sliceFrom("raj")
            32 -> sliceFrom("bij")
            33 -> sliceFrom("cij")
            34 -> sliceFrom("dij")
            35 -> sliceFrom("lij")
            36 -> sliceFrom("nij")
            37 -> sliceFrom("mij")
            38 -> sliceFrom("\u017Eij")
            39 -> sliceFrom("gij")
            40 -> sliceFrom("fij")
            41 -> sliceFrom("pij")
            42 -> sliceFrom("rij")
            43 -> sliceFrom("sij")
            44 -> sliceFrom("tij")
            45 -> sliceFrom("zij")
            46 -> sliceFrom("nal")
            47 -> sliceFrom("ijal")
            48 -> sliceFrom("ozil")
            49 -> sliceFrom("olov")
            50 -> sliceFrom("ol")
            51 -> sliceFrom("lem")
            52 -> sliceFrom("ram")
            53 -> sliceFrom("ar")
            54 -> sliceFrom("dr")
            55 -> sliceFrom("er")
            56 -> sliceFrom("or")
            57 -> sliceFrom("es")
            58 -> sliceFrom("is")
            59 -> sliceFrom("ta\u0161")
            60 -> sliceFrom("na\u0161")
            61 -> sliceFrom("ja\u0161")
            62 -> sliceFrom("ka\u0161")
            63 -> sliceFrom("ba\u0161")
            64 -> sliceFrom("ga\u0161")
            65 -> sliceFrom("va\u0161")
            66 -> sliceFrom("e\u0161")
            67 -> sliceFrom("i\u0161")
            68 -> sliceFrom("ikat")
            69 -> sliceFrom("lat")
            70 -> sliceFrom("et")
            71 -> sliceFrom("est")
            72 -> sliceFrom("ist")
            73 -> sliceFrom("kst")
            74 -> sliceFrom("ost")
            75 -> sliceFrom("i\u0161t")
            76 -> sliceFrom("ova")
            77 -> sliceFrom("av")
            78 -> sliceFrom("ev")
            79 -> sliceFrom("iv")
            80 -> sliceFrom("ov")
            81 -> sliceFrom("mov")
            82 -> sliceFrom("lov")
            83 -> sliceFrom("el")
            84 -> sliceFrom("anj")
            85 -> sliceFrom("enj")
            86 -> sliceFrom("\u0161nj")
            87 -> sliceFrom("en")
            88 -> sliceFrom("\u0161n")
            89 -> sliceFrom("\u010Din")
            90 -> sliceFrom("ro\u0161i")
            91 -> sliceFrom("o\u0161")
            92 -> sliceFrom("evit")
            93 -> sliceFrom("ovit")
            94 -> sliceFrom("ast")
            95 -> sliceFrom("k")
            96 -> sliceFrom("eva")
            97 -> sliceFrom("ava")
            98 -> sliceFrom("iva")
            99 -> sliceFrom("uva")
            100 -> sliceFrom("ir")
            101 -> sliceFrom("a\u010D")
            102 -> sliceFrom("a\u010Da")
            103 -> sliceFrom("ni")
            104 -> sliceFrom("a")
            105 -> sliceFrom("ur")
            106 -> sliceFrom("astaj")
            107 -> sliceFrom("istaj")
            108 -> sliceFrom("ostaj")
            109 -> sliceFrom("aj")
            110 -> sliceFrom("asta")
            111 -> sliceFrom("ista")
            112 -> sliceFrom("osta")
            113 -> sliceFrom("ta")
            114 -> sliceFrom("inj")
            115 -> sliceFrom("as")
            116 -> sliceFrom("i")
            117 -> sliceFrom("lu\u010D")
            118 -> sliceFrom("jeti")
            119 -> sliceFrom("e")
            120 -> sliceFrom("at")
            121 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("luc")
            }
            122 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("snj")
            }
            123 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("os")
            }
            124 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("ac")
            }
            125 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("ec")
            }
            126 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("uc")
            }
            127 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("rosi")
            }
            128 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("aca")
            }
            129 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("jas")
            }
            130 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("tas")
            }
            131 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("gas")
            }
            132 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("nas")
            }
            133 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("kas")
            }
            134 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("vas")
            }
            135 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("bas")
            }
            136 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("as")
            }
            137 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("cin")
            }
            138 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("astaj")
            }
            139 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("istaj")
            }
            140 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("ostaj")
            }
            141 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("asta")
            }
            142 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("ista")
            }
            143 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("osta")
            }
            144 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("ava")
            }
            145 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("eva")
            }
            146 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("iva")
            }
            147 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("uva")
            }
            148 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("ova")
            }
            149 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("jeti")
            }
            150 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("inj")
            }
            151 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("ist")
            }
            152 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("es")
            }
            153 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("et")
            }
            154 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("is")
            }
            155 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("ir")
            }
            156 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("ur")
            }
            157 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("uj")
            }
            158 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("ni")
            }
            159 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("sn")
            }
            160 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("ta")
            }
            161 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("a")
            }
            162 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("i")
            }
            163 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("e")
            }
            164 -> {
                if (!(bNoDiacritics)) {
                    return false
                }
                sliceFrom("n")
            }
        }
        return true
    }

    private fun Step3(): Boolean {
        ket = cursor
        if (findAmongB(A_3) == 0) {
            return false
        }
        bra = cursor
        if (!R1()) {
            return false
        }
        sliceFrom("")
        return true
    }

    override fun stem(): Boolean {
        cyrToLat()
        prelude()
        markRegions()
        limitBackward = cursor
        cursor = limit
        var v_4 = limit - cursor
        Step1()
        cursor = limit - v_4
        var v_5 = limit - cursor
        lab0@ do {
            lab1@ do {
                var v_6 = limit - cursor
                lab2@ do {
                    if (!Step2()) {
                        break@lab2
                    }
                    break@lab1
                } while (false)
                cursor = limit - v_6
                if (!Step3()) {
                    break@lab0
                }
            } while (false)
        } while (false)
        cursor = limit - v_5
        cursor = limitBackward
        return true
    }

    private companion object {
        val A_0 = arrayOf(
            Among("\u0430", -1, 1),
            Among("\u0431", -1, 2),
            Among("\u0432", -1, 3),
            Among("\u0433", -1, 4),
            Among("\u0434", -1, 5),
            Among("\u0435", -1, 7),
            Among("\u0436", -1, 8),
            Among("\u0437", -1, 9),
            Among("\u0438", -1, 10),
            Among("\u043A", -1, 12),
            Among("\u043B", -1, 13),
            Among("\u043C", -1, 15),
            Among("\u043D", -1, 16),
            Among("\u043E", -1, 18),
            Among("\u043F", -1, 19),
            Among("\u0440", -1, 20),
            Among("\u0441", -1, 21),
            Among("\u0442", -1, 22),
            Among("\u0443", -1, 24),
            Among("\u0444", -1, 25),
            Among("\u0445", -1, 26),
            Among("\u0446", -1, 27),
            Among("\u0447", -1, 28),
            Among("\u0448", -1, 30),
            Among("\u0452", -1, 6),
            Among("\u0458", -1, 11),
            Among("\u0459", -1, 14),
            Among("\u045A", -1, 17),
            Among("\u045B", -1, 23),
            Among("\u045F", -1, 29),
        )

        val A_1 = arrayOf(
            Among("daba", -1, 73),
            Among("ajaca", -1, 12),
            Among("ejaca", -1, 14),
            Among("ljaca", -1, 13),
            Among("njaca", -1, 85),
            Among("ojaca", -1, 15),
            Among("alaca", -1, 82),
            Among("elaca", -1, 83),
            Among("olaca", -1, 84),
            Among("maca", -1, 75),
            Among("naca", -1, 76),
            Among("raca", -1, 81),
            Among("saca", -1, 80),
            Among("vaca", -1, 79),
            Among("\u0161aca", -1, 18),
            Among("aoca", -1, 82),
            Among("acaka", -1, 55),
            Among("ajaka", -1, 16),
            Among("ojaka", -1, 17),
            Among("anaka", -1, 78),
            Among("ataka", -1, 58),
            Among("etaka", -1, 59),
            Among("itaka", -1, 60),
            Among("otaka", -1, 61),
            Among("utaka", -1, 62),
            Among("a\u010Daka", -1, 54),
            Among("esama", -1, 67),
            Among("izama", -1, 87),
            Among("jacima", -1, 5),
            Among("nicima", -1, 23),
            Among("ticima", -1, 24),
            Among("teticima", 30, 21),
            Among("zicima", -1, 25),
            Among("atcima", -1, 58),
            Among("utcima", -1, 62),
            Among("\u010Dcima", -1, 74),
            Among("pesima", -1, 2),
            Among("inzima", -1, 19),
            Among("lozima", -1, 1),
            Among("metara", -1, 68),
            Among("centara", -1, 69),
            Among("istara", -1, 70),
            Among("ekata", -1, 86),
            Among("anata", -1, 53),
            Among("nstava", -1, 22),
            Among("kustava", -1, 29),
            Among("ajac", -1, 12),
            Among("ejac", -1, 14),
            Among("ljac", -1, 13),
            Among("njac", -1, 85),
            Among("anjac", 49, 11),
            Among("ojac", -1, 15),
            Among("alac", -1, 82),
            Among("elac", -1, 83),
            Among("olac", -1, 84),
            Among("mac", -1, 75),
            Among("nac", -1, 76),
            Among("rac", -1, 81),
            Among("sac", -1, 80),
            Among("vac", -1, 79),
            Among("\u0161ac", -1, 18),
            Among("jebe", -1, 88),
            Among("olce", -1, 84),
            Among("kuse", -1, 27),
            Among("rave", -1, 42),
            Among("save", -1, 52),
            Among("\u0161ave", -1, 51),
            Among("baci", -1, 89),
            Among("jaci", -1, 5),
            Among("tvenici", -1, 20),
            Among("snici", -1, 26),
            Among("tetici", -1, 21),
            Among("bojci", -1, 4),
            Among("vojci", -1, 3),
            Among("ojsci", -1, 66),
            Among("atci", -1, 58),
            Among("itci", -1, 60),
            Among("utci", -1, 62),
            Among("\u010Dci", -1, 74),
            Among("pesi", -1, 2),
            Among("inzi", -1, 19),
            Among("lozi", -1, 1),
            Among("acak", -1, 55),
            Among("usak", -1, 57),
            Among("atak", -1, 58),
            Among("etak", -1, 59),
            Among("itak", -1, 60),
            Among("otak", -1, 61),
            Among("utak", -1, 62),
            Among("a\u010Dak", -1, 54),
            Among("u\u0161ak", -1, 56),
            Among("izam", -1, 87),
            Among("tican", -1, 65),
            Among("cajan", -1, 7),
            Among("\u010Dajan", -1, 6),
            Among("voljan", -1, 77),
            Among("eskan", -1, 63),
            Among("alan", -1, 40),
            Among("bilan", -1, 33),
            Among("gilan", -1, 37),
            Among("nilan", -1, 39),
            Among("rilan", -1, 38),
            Among("silan", -1, 36),
            Among("tilan", -1, 34),
            Among("avilan", -1, 35),
            Among("laran", -1, 9),
            Among("eran", -1, 8),
            Among("asan", -1, 91),
            Among("esan", -1, 10),
            Among("dusan", -1, 31),
            Among("kusan", -1, 28),
            Among("atan", -1, 47),
            Among("pletan", -1, 50),
            Among("tetan", -1, 49),
            Among("antan", -1, 32),
            Among("pravan", -1, 44),
            Among("stavan", -1, 43),
            Among("sivan", -1, 46),
            Among("tivan", -1, 45),
            Among("ozan", -1, 41),
            Among("ti\u010Dan", -1, 64),
            Among("a\u0161an", -1, 90),
            Among("du\u0161an", -1, 30),
            Among("metar", -1, 68),
            Among("centar", -1, 69),
            Among("istar", -1, 70),
            Among("ekat", -1, 86),
            Among("enat", -1, 48),
            Among("oscu", -1, 72),
            Among("o\u0161\u0107u", -1, 71),
        )

        val A_2 = arrayOf(
            Among("aca", -1, 124),
            Among("eca", -1, 125),
            Among("uca", -1, 126),
            Among("ga", -1, 20),
            Among("acega", 3, 124),
            Among("ecega", 3, 125),
            Among("ucega", 3, 126),
            Among("anjijega", 3, 84),
            Among("enjijega", 3, 85),
            Among("snjijega", 3, 122),
            Among("\u0161njijega", 3, 86),
            Among("kijega", 3, 95),
            Among("skijega", 11, 1),
            Among("\u0161kijega", 11, 2),
            Among("elijega", 3, 83),
            Among("nijega", 3, 13),
            Among("osijega", 3, 123),
            Among("atijega", 3, 120),
            Among("evitijega", 3, 92),
            Among("ovitijega", 3, 93),
            Among("astijega", 3, 94),
            Among("avijega", 3, 77),
            Among("evijega", 3, 78),
            Among("ivijega", 3, 79),
            Among("ovijega", 3, 80),
            Among("o\u0161ijega", 3, 91),
            Among("anjega", 3, 84),
            Among("enjega", 3, 85),
            Among("snjega", 3, 122),
            Among("\u0161njega", 3, 86),
            Among("kega", 3, 95),
            Among("skega", 30, 1),
            Among("\u0161kega", 30, 2),
            Among("elega", 3, 83),
            Among("nega", 3, 13),
            Among("anega", 34, 10),
            Among("enega", 34, 87),
            Among("snega", 34, 159),
            Among("\u0161nega", 34, 88),
            Among("osega", 3, 123),
            Among("atega", 3, 120),
            Among("evitega", 3, 92),
            Among("ovitega", 3, 93),
            Among("astega", 3, 94),
            Among("avega", 3, 77),
            Among("evega", 3, 78),
            Among("ivega", 3, 79),
            Among("ovega", 3, 80),
            Among("a\u0107ega", 3, 14),
            Among("e\u0107ega", 3, 15),
            Among("u\u0107ega", 3, 16),
            Among("o\u0161ega", 3, 91),
            Among("acoga", 3, 124),
            Among("ecoga", 3, 125),
            Among("ucoga", 3, 126),
            Among("anjoga", 3, 84),
            Among("enjoga", 3, 85),
            Among("snjoga", 3, 122),
            Among("\u0161njoga", 3, 86),
            Among("koga", 3, 95),
            Among("skoga", 59, 1),
            Among("\u0161koga", 59, 2),
            Among("loga", 3, 19),
            Among("eloga", 62, 83),
            Among("noga", 3, 13),
            Among("cinoga", 64, 137),
            Among("\u010Dinoga", 64, 89),
            Among("osoga", 3, 123),
            Among("atoga", 3, 120),
            Among("evitoga", 3, 92),
            Among("ovitoga", 3, 93),
            Among("astoga", 3, 94),
            Among("avoga", 3, 77),
            Among("evoga", 3, 78),
            Among("ivoga", 3, 79),
            Among("ovoga", 3, 80),
            Among("a\u0107oga", 3, 14),
            Among("e\u0107oga", 3, 15),
            Among("u\u0107oga", 3, 16),
            Among("o\u0161oga", 3, 91),
            Among("uga", 3, 18),
            Among("aja", -1, 109),
            Among("caja", 81, 26),
            Among("laja", 81, 30),
            Among("raja", 81, 31),
            Among("\u0107aja", 81, 28),
            Among("\u010Daja", 81, 27),
            Among("\u0111aja", 81, 29),
            Among("bija", -1, 32),
            Among("cija", -1, 33),
            Among("dija", -1, 34),
            Among("fija", -1, 40),
            Among("gija", -1, 39),
            Among("anjija", -1, 84),
            Among("enjija", -1, 85),
            Among("snjija", -1, 122),
            Among("\u0161njija", -1, 86),
            Among("kija", -1, 95),
            Among("skija", 97, 1),
            Among("\u0161kija", 97, 2),
            Among("lija", -1, 24),
            Among("elija", 100, 83),
            Among("mija", -1, 37),
            Among("nija", -1, 13),
            Among("ganija", 103, 9),
            Among("manija", 103, 6),
            Among("panija", 103, 7),
            Among("ranija", 103, 8),
            Among("tanija", 103, 5),
            Among("pija", -1, 41),
            Among("rija", -1, 42),
            Among("rarija", 110, 21),
            Among("sija", -1, 23),
            Among("osija", 112, 123),
            Among("tija", -1, 44),
            Among("atija", 114, 120),
            Among("evitija", 114, 92),
            Among("ovitija", 114, 93),
            Among("otija", 114, 22),
            Among("astija", 114, 94),
            Among("avija", -1, 77),
            Among("evija", -1, 78),
            Among("ivija", -1, 79),
            Among("ovija", -1, 80),
            Among("zija", -1, 45),
            Among("o\u0161ija", -1, 91),
            Among("\u017Eija", -1, 38),
            Among("anja", -1, 84),
            Among("enja", -1, 85),
            Among("snja", -1, 122),
            Among("\u0161nja", -1, 86),
            Among("ka", -1, 95),
            Among("ska", 131, 1),
            Among("\u0161ka", 131, 2),
            Among("ala", -1, 104),
            Among("acala", 134, 128),
            Among("astajala", 134, 106),
            Among("istajala", 134, 107),
            Among("ostajala", 134, 108),
            Among("ijala", 134, 47),
            Among("injala", 134, 114),
            Among("nala", 134, 46),
            Among("irala", 134, 100),
            Among("urala", 134, 105),
            Among("tala", 134, 113),
            Among("astala", 144, 110),
            Among("istala", 144, 111),
            Among("ostala", 144, 112),
            Among("avala", 134, 97),
            Among("evala", 134, 96),
            Among("ivala", 134, 98),
            Among("ovala", 134, 76),
            Among("uvala", 134, 99),
            Among("a\u010Dala", 134, 102),
            Among("ela", -1, 83),
            Among("ila", -1, 116),
            Among("acila", 155, 124),
            Among("lucila", 155, 121),
            Among("nila", 155, 103),
            Among("astanila", 158, 110),
            Among("istanila", 158, 111),
            Among("ostanila", 158, 112),
            Among("rosila", 155, 127),
            Among("jetila", 155, 118),
            Among("ozila", 155, 48),
            Among("a\u010Dila", 155, 101),
            Among("lu\u010Dila", 155, 117),
            Among("ro\u0161ila", 155, 90),
            Among("ola", -1, 50),
            Among("asla", -1, 115),
            Among("nula", -1, 13),
            Among("gama", -1, 20),
            Among("logama", 171, 19),
            Among("ugama", 171, 18),
            Among("ajama", -1, 109),
            Among("cajama", 174, 26),
            Among("lajama", 174, 30),
            Among("rajama", 174, 31),
            Among("\u0107ajama", 174, 28),
            Among("\u010Dajama", 174, 27),
            Among("\u0111ajama", 174, 29),
            Among("bijama", -1, 32),
            Among("cijama", -1, 33),
            Among("dijama", -1, 34),
            Among("fijama", -1, 40),
            Among("gijama", -1, 39),
            Among("lijama", -1, 35),
            Among("mijama", -1, 37),
            Among("nijama", -1, 36),
            Among("ganijama", 188, 9),
            Among("manijama", 188, 6),
            Among("panijama", 188, 7),
            Among("ranijama", 188, 8),
            Among("tanijama", 188, 5),
            Among("pijama", -1, 41),
            Among("rijama", -1, 42),
            Among("sijama", -1, 43),
            Among("tijama", -1, 44),
            Among("zijama", -1, 45),
            Among("\u017Eijama", -1, 38),
            Among("alama", -1, 104),
            Among("ijalama", 200, 47),
            Among("nalama", 200, 46),
            Among("elama", -1, 119),
            Among("ilama", -1, 116),
            Among("ramama", -1, 52),
            Among("lemama", -1, 51),
            Among("inama", -1, 11),
            Among("cinama", 207, 137),
            Among("\u010Dinama", 207, 89),
            Among("rama", -1, 52),
            Among("arama", 210, 53),
            Among("drama", 210, 54),
            Among("erama", 210, 55),
            Among("orama", 210, 56),
            Among("basama", -1, 135),
            Among("gasama", -1, 131),
            Among("jasama", -1, 129),
            Among("kasama", -1, 133),
            Among("nasama", -1, 132),
            Among("tasama", -1, 130),
            Among("vasama", -1, 134),
            Among("esama", -1, 152),
            Among("isama", -1, 154),
            Among("etama", -1, 70),
            Among("estama", -1, 71),
            Among("istama", -1, 72),
            Among("kstama", -1, 73),
            Among("ostama", -1, 74),
            Among("avama", -1, 77),
            Among("evama", -1, 78),
            Among("ivama", -1, 79),
            Among("ba\u0161ama", -1, 63),
            Among("ga\u0161ama", -1, 64),
            Among("ja\u0161ama", -1, 61),
            Among("ka\u0161ama", -1, 62),
            Among("na\u0161ama", -1, 60),
            Among("ta\u0161ama", -1, 59),
            Among("va\u0161ama", -1, 65),
            Among("e\u0161ama", -1, 66),
            Among("i\u0161ama", -1, 67),
            Among("lema", -1, 51),
            Among("acima", -1, 124),
            Among("ecima", -1, 125),
            Among("ucima", -1, 126),
            Among("ajima", -1, 109),
            Among("cajima", 245, 26),
            Among("lajima", 245, 30),
            Among("rajima", 245, 31),
            Among("\u0107ajima", 245, 28),
            Among("\u010Dajima", 245, 27),
            Among("\u0111ajima", 245, 29),
            Among("bijima", -1, 32),
            Among("cijima", -1, 33),
            Among("dijima", -1, 34),
            Among("fijima", -1, 40),
            Among("gijima", -1, 39),
            Among("anjijima", -1, 84),
            Among("enjijima", -1, 85),
            Among("snjijima", -1, 122),
            Among("\u0161njijima", -1, 86),
            Among("kijima", -1, 95),
            Among("skijima", 261, 1),
            Among("\u0161kijima", 261, 2),
            Among("lijima", -1, 35),
            Among("elijima", 264, 83),
            Among("mijima", -1, 37),
            Among("nijima", -1, 13),
            Among("ganijima", 267, 9),
            Among("manijima", 267, 6),
            Among("panijima", 267, 7),
            Among("ranijima", 267, 8),
            Among("tanijima", 267, 5),
            Among("pijima", -1, 41),
            Among("rijima", -1, 42),
            Among("sijima", -1, 43),
            Among("osijima", 275, 123),
            Among("tijima", -1, 44),
            Among("atijima", 277, 120),
            Among("evitijima", 277, 92),
            Among("ovitijima", 277, 93),
            Among("astijima", 277, 94),
            Among("avijima", -1, 77),
            Among("evijima", -1, 78),
            Among("ivijima", -1, 79),
            Among("ovijima", -1, 80),
            Among("zijima", -1, 45),
            Among("o\u0161ijima", -1, 91),
            Among("\u017Eijima", -1, 38),
            Among("anjima", -1, 84),
            Among("enjima", -1, 85),
            Among("snjima", -1, 122),
            Among("\u0161njima", -1, 86),
            Among("kima", -1, 95),
            Among("skima", 293, 1),
            Among("\u0161kima", 293, 2),
            Among("alima", -1, 104),
            Among("ijalima", 296, 47),
            Among("nalima", 296, 46),
            Among("elima", -1, 83),
            Among("ilima", -1, 116),
            Among("ozilima", 300, 48),
            Among("olima", -1, 50),
            Among("lemima", -1, 51),
            Among("nima", -1, 13),
            Among("anima", 304, 10),
            Among("inima", 304, 11),
            Among("cinima", 306, 137),
            Among("\u010Dinima", 306, 89),
            Among("onima", 304, 12),
            Among("arima", -1, 53),
            Among("drima", -1, 54),
            Among("erima", -1, 55),
            Among("orima", -1, 56),
            Among("basima", -1, 135),
            Among("gasima", -1, 131),
            Among("jasima", -1, 129),
            Among("kasima", -1, 133),
            Among("nasima", -1, 132),
            Among("tasima", -1, 130),
            Among("vasima", -1, 134),
            Among("esima", -1, 57),
            Among("isima", -1, 58),
            Among("osima", -1, 123),
            Among("atima", -1, 120),
            Among("ikatima", 324, 68),
            Among("latima", 324, 69),
            Among("etima", -1, 70),
            Among("evitima", -1, 92),
            Among("ovitima", -1, 93),
            Among("astima", -1, 94),
            Among("estima", -1, 71),
            Among("istima", -1, 72),
            Among("kstima", -1, 73),
            Among("ostima", -1, 74),
            Among("i\u0161tima", -1, 75),
            Among("avima", -1, 77),
            Among("evima", -1, 78),
            Among("ajevima", 337, 109),
            Among("cajevima", 338, 26),
            Among("lajevima", 338, 30),
            Among("rajevima", 338, 31),
            Among("\u0107ajevima", 338, 28),
            Among("\u010Dajevima", 338, 27),
            Among("\u0111ajevima", 338, 29),
            Among("ivima", -1, 79),
            Among("ovima", -1, 80),
            Among("govima", 346, 20),
            Among("ugovima", 347, 17),
            Among("lovima", 346, 82),
            Among("olovima", 349, 49),
            Among("movima", 346, 81),
            Among("onovima", 346, 12),
            Among("stvima", -1, 3),
            Among("\u0161tvima", -1, 4),
            Among("a\u0107ima", -1, 14),
            Among("e\u0107ima", -1, 15),
            Among("u\u0107ima", -1, 16),
            Among("ba\u0161ima", -1, 63),
            Among("ga\u0161ima", -1, 64),
            Among("ja\u0161ima", -1, 61),
            Among("ka\u0161ima", -1, 62),
            Among("na\u0161ima", -1, 60),
            Among("ta\u0161ima", -1, 59),
            Among("va\u0161ima", -1, 65),
            Among("e\u0161ima", -1, 66),
            Among("i\u0161ima", -1, 67),
            Among("o\u0161ima", -1, 91),
            Among("na", -1, 13),
            Among("ana", 368, 10),
            Among("acana", 369, 128),
            Among("urana", 369, 105),
            Among("tana", 369, 113),
            Among("avana", 369, 97),
            Among("evana", 369, 96),
            Among("ivana", 369, 98),
            Among("uvana", 369, 99),
            Among("a\u010Dana", 369, 102),
            Among("acena", 368, 124),
            Among("lucena", 368, 121),
            Among("a\u010Dena", 368, 101),
            Among("lu\u010Dena", 368, 117),
            Among("ina", 368, 11),
            Among("cina", 382, 137),
            Among("anina", 382, 10),
            Among("\u010Dina", 382, 89),
            Among("ona", 368, 12),
            Among("ara", -1, 53),
            Among("dra", -1, 54),
            Among("era", -1, 55),
            Among("ora", -1, 56),
            Among("basa", -1, 135),
            Among("gasa", -1, 131),
            Among("jasa", -1, 129),
            Among("kasa", -1, 133),
            Among("nasa", -1, 132),
            Among("tasa", -1, 130),
            Among("vasa", -1, 134),
            Among("esa", -1, 57),
            Among("isa", -1, 58),
            Among("osa", -1, 123),
            Among("ata", -1, 120),
            Among("ikata", 401, 68),
            Among("lata", 401, 69),
            Among("eta", -1, 70),
            Among("evita", -1, 92),
            Among("ovita", -1, 93),
            Among("asta", -1, 94),
            Among("esta", -1, 71),
            Among("ista", -1, 72),
            Among("ksta", -1, 73),
            Among("osta", -1, 74),
            Among("nuta", -1, 13),
            Among("i\u0161ta", -1, 75),
            Among("ava", -1, 77),
            Among("eva", -1, 78),
            Among("ajeva", 415, 109),
            Among("cajeva", 416, 26),
            Among("lajeva", 416, 30),
            Among("rajeva", 416, 31),
            Among("\u0107ajeva", 416, 28),
            Among("\u010Dajeva", 416, 27),
            Among("\u0111ajeva", 416, 29),
            Among("iva", -1, 79),
            Among("ova", -1, 80),
            Among("gova", 424, 20),
            Among("ugova", 425, 17),
            Among("lova", 424, 82),
            Among("olova", 427, 49),
            Among("mova", 424, 81),
            Among("onova", 424, 12),
            Among("stva", -1, 3),
            Among("\u0161tva", -1, 4),
            Among("a\u0107a", -1, 14),
            Among("e\u0107a", -1, 15),
            Among("u\u0107a", -1, 16),
            Among("ba\u0161a", -1, 63),
            Among("ga\u0161a", -1, 64),
            Among("ja\u0161a", -1, 61),
            Among("ka\u0161a", -1, 62),
            Among("na\u0161a", -1, 60),
            Among("ta\u0161a", -1, 59),
            Among("va\u0161a", -1, 65),
            Among("e\u0161a", -1, 66),
            Among("i\u0161a", -1, 67),
            Among("o\u0161a", -1, 91),
            Among("ace", -1, 124),
            Among("ece", -1, 125),
            Among("uce", -1, 126),
            Among("luce", 448, 121),
            Among("astade", -1, 110),
            Among("istade", -1, 111),
            Among("ostade", -1, 112),
            Among("ge", -1, 20),
            Among("loge", 453, 19),
            Among("uge", 453, 18),
            Among("aje", -1, 104),
            Among("caje", 456, 26),
            Among("laje", 456, 30),
            Among("raje", 456, 31),
            Among("astaje", 456, 106),
            Among("istaje", 456, 107),
            Among("ostaje", 456, 108),
            Among("\u0107aje", 456, 28),
            Among("\u010Daje", 456, 27),
            Among("\u0111aje", 456, 29),
            Among("ije", -1, 116),
            Among("bije", 466, 32),
            Among("cije", 466, 33),
            Among("dije", 466, 34),
            Among("fije", 466, 40),
            Among("gije", 466, 39),
            Among("anjije", 466, 84),
            Among("enjije", 466, 85),
            Among("snjije", 466, 122),
            Among("\u0161njije", 466, 86),
            Among("kije", 466, 95),
            Among("skije", 476, 1),
            Among("\u0161kije", 476, 2),
            Among("lije", 466, 35),
            Among("elije", 479, 83),
            Among("mije", 466, 37),
            Among("nije", 466, 13),
            Among("ganije", 482, 9),
            Among("manije", 482, 6),
            Among("panije", 482, 7),
            Among("ranije", 482, 8),
            Among("tanije", 482, 5),
            Among("pije", 466, 41),
            Among("rije", 466, 42),
            Among("sije", 466, 43),
            Among("osije", 490, 123),
            Among("tije", 466, 44),
            Among("atije", 492, 120),
            Among("evitije", 492, 92),
            Among("ovitije", 492, 93),
            Among("astije", 492, 94),
            Among("avije", 466, 77),
            Among("evije", 466, 78),
            Among("ivije", 466, 79),
            Among("ovije", 466, 80),
            Among("zije", 466, 45),
            Among("o\u0161ije", 466, 91),
            Among("\u017Eije", 466, 38),
            Among("anje", -1, 84),
            Among("enje", -1, 85),
            Among("snje", -1, 122),
            Among("\u0161nje", -1, 86),
            Among("uje", -1, 25),
            Among("lucuje", 508, 121),
            Among("iruje", 508, 100),
            Among("lu\u010Duje", 508, 117),
            Among("ke", -1, 95),
            Among("ske", 512, 1),
            Among("\u0161ke", 512, 2),
            Among("ale", -1, 104),
            Among("acale", 515, 128),
            Among("astajale", 515, 106),
            Among("istajale", 515, 107),
            Among("ostajale", 515, 108),
            Among("ijale", 515, 47),
            Among("injale", 515, 114),
            Among("nale", 515, 46),
            Among("irale", 515, 100),
            Among("urale", 515, 105),
            Among("tale", 515, 113),
            Among("astale", 525, 110),
            Among("istale", 525, 111),
            Among("ostale", 525, 112),
            Among("avale", 515, 97),
            Among("evale", 515, 96),
            Among("ivale", 515, 98),
            Among("ovale", 515, 76),
            Among("uvale", 515, 99),
            Among("a\u010Dale", 515, 102),
            Among("ele", -1, 83),
            Among("ile", -1, 116),
            Among("acile", 536, 124),
            Among("lucile", 536, 121),
            Among("nile", 536, 103),
            Among("rosile", 536, 127),
            Among("jetile", 536, 118),
            Among("ozile", 536, 48),
            Among("a\u010Dile", 536, 101),
            Among("lu\u010Dile", 536, 117),
            Among("ro\u0161ile", 536, 90),
            Among("ole", -1, 50),
            Among("asle", -1, 115),
            Among("nule", -1, 13),
            Among("rame", -1, 52),
            Among("leme", -1, 51),
            Among("acome", -1, 124),
            Among("ecome", -1, 125),
            Among("ucome", -1, 126),
            Among("anjome", -1, 84),
            Among("enjome", -1, 85),
            Among("snjome", -1, 122),
            Among("\u0161njome", -1, 86),
            Among("kome", -1, 95),
            Among("skome", 558, 1),
            Among("\u0161kome", 558, 2),
            Among("elome", -1, 83),
            Among("nome", -1, 13),
            Among("cinome", 562, 137),
            Among("\u010Dinome", 562, 89),
            Among("osome", -1, 123),
            Among("atome", -1, 120),
            Among("evitome", -1, 92),
            Among("ovitome", -1, 93),
            Among("astome", -1, 94),
            Among("avome", -1, 77),
            Among("evome", -1, 78),
            Among("ivome", -1, 79),
            Among("ovome", -1, 80),
            Among("a\u0107ome", -1, 14),
            Among("e\u0107ome", -1, 15),
            Among("u\u0107ome", -1, 16),
            Among("o\u0161ome", -1, 91),
            Among("ne", -1, 13),
            Among("ane", 578, 10),
            Among("acane", 579, 128),
            Among("urane", 579, 105),
            Among("tane", 579, 113),
            Among("astane", 582, 110),
            Among("istane", 582, 111),
            Among("ostane", 582, 112),
            Among("avane", 579, 97),
            Among("evane", 579, 96),
            Among("ivane", 579, 98),
            Among("uvane", 579, 99),
            Among("a\u010Dane", 579, 102),
            Among("acene", 578, 124),
            Among("lucene", 578, 121),
            Among("a\u010Dene", 578, 101),
            Among("lu\u010Dene", 578, 117),
            Among("ine", 578, 11),
            Among("cine", 595, 137),
            Among("anine", 595, 10),
            Among("\u010Dine", 595, 89),
            Among("one", 578, 12),
            Among("are", -1, 53),
            Among("dre", -1, 54),
            Among("ere", -1, 55),
            Among("ore", -1, 56),
            Among("ase", -1, 161),
            Among("base", 604, 135),
            Among("acase", 604, 128),
            Among("gase", 604, 131),
            Among("jase", 604, 129),
            Among("astajase", 608, 138),
            Among("istajase", 608, 139),
            Among("ostajase", 608, 140),
            Among("injase", 608, 150),
            Among("kase", 604, 133),
            Among("nase", 604, 132),
            Among("irase", 604, 155),
            Among("urase", 604, 156),
            Among("tase", 604, 130),
            Among("vase", 604, 134),
            Among("avase", 618, 144),
            Among("evase", 618, 145),
            Among("ivase", 618, 146),
            Among("ovase", 618, 148),
            Among("uvase", 618, 147),
            Among("ese", -1, 57),
            Among("ise", -1, 58),
            Among("acise", 625, 124),
            Among("lucise", 625, 121),
            Among("rosise", 625, 127),
            Among("jetise", 625, 149),
            Among("ose", -1, 123),
            Among("astadose", 630, 141),
            Among("istadose", 630, 142),
            Among("ostadose", 630, 143),
            Among("ate", -1, 104),
            Among("acate", 634, 128),
            Among("ikate", 634, 68),
            Among("late", 634, 69),
            Among("irate", 634, 100),
            Among("urate", 634, 105),
            Among("tate", 634, 113),
            Among("avate", 634, 97),
            Among("evate", 634, 96),
            Among("ivate", 634, 98),
            Among("uvate", 634, 99),
            Among("a\u010Date", 634, 102),
            Among("ete", -1, 70),
            Among("astadete", 646, 110),
            Among("istadete", 646, 111),
            Among("ostadete", 646, 112),
            Among("astajete", 646, 106),
            Among("istajete", 646, 107),
            Among("ostajete", 646, 108),
            Among("ijete", 646, 116),
            Among("injete", 646, 114),
            Among("ujete", 646, 25),
            Among("lucujete", 655, 121),
            Among("irujete", 655, 100),
            Among("lu\u010Dujete", 655, 117),
            Among("nete", 646, 13),
            Among("astanete", 659, 110),
            Among("istanete", 659, 111),
            Among("ostanete", 659, 112),
            Among("astete", 646, 115),
            Among("ite", -1, 116),
            Among("acite", 664, 124),
            Among("lucite", 664, 121),
            Among("nite", 664, 13),
            Among("astanite", 667, 110),
            Among("istanite", 667, 111),
            Among("ostanite", 667, 112),
            Among("rosite", 664, 127),
            Among("jetite", 664, 118),
            Among("astite", 664, 115),
            Among("evite", 664, 92),
            Among("ovite", 664, 93),
            Among("a\u010Dite", 664, 101),
            Among("lu\u010Dite", 664, 117),
            Among("ro\u0161ite", 664, 90),
            Among("ajte", -1, 104),
            Among("urajte", 679, 105),
            Among("tajte", 679, 113),
            Among("astajte", 681, 106),
            Among("istajte", 681, 107),
            Among("ostajte", 681, 108),
            Among("avajte", 679, 97),
            Among("evajte", 679, 96),
            Among("ivajte", 679, 98),
            Among("uvajte", 679, 99),
            Among("ijte", -1, 116),
            Among("lucujte", -1, 121),
            Among("irujte", -1, 100),
            Among("lu\u010Dujte", -1, 117),
            Among("aste", -1, 94),
            Among("acaste", 693, 128),
            Among("astajaste", 693, 106),
            Among("istajaste", 693, 107),
            Among("ostajaste", 693, 108),
            Among("injaste", 693, 114),
            Among("iraste", 693, 100),
            Among("uraste", 693, 105),
            Among("taste", 693, 113),
            Among("avaste", 693, 97),
            Among("evaste", 693, 96),
            Among("ivaste", 693, 98),
            Among("ovaste", 693, 76),
            Among("uvaste", 693, 99),
            Among("a\u010Daste", 693, 102),
            Among("este", -1, 71),
            Among("iste", -1, 72),
            Among("aciste", 709, 124),
            Among("luciste", 709, 121),
            Among("niste", 709, 103),
            Among("rosiste", 709, 127),
            Among("jetiste", 709, 118),
            Among("a\u010Diste", 709, 101),
            Among("lu\u010Diste", 709, 117),
            Among("ro\u0161iste", 709, 90),
            Among("kste", -1, 73),
            Among("oste", -1, 74),
            Among("astadoste", 719, 110),
            Among("istadoste", 719, 111),
            Among("ostadoste", 719, 112),
            Among("nuste", -1, 13),
            Among("i\u0161te", -1, 75),
            Among("ave", -1, 77),
            Among("eve", -1, 78),
            Among("ajeve", 726, 109),
            Among("cajeve", 727, 26),
            Among("lajeve", 727, 30),
            Among("rajeve", 727, 31),
            Among("\u0107ajeve", 727, 28),
            Among("\u010Dajeve", 727, 27),
            Among("\u0111ajeve", 727, 29),
            Among("ive", -1, 79),
            Among("ove", -1, 80),
            Among("gove", 735, 20),
            Among("ugove", 736, 17),
            Among("love", 735, 82),
            Among("olove", 738, 49),
            Among("move", 735, 81),
            Among("onove", 735, 12),
            Among("a\u0107e", -1, 14),
            Among("e\u0107e", -1, 15),
            Among("u\u0107e", -1, 16),
            Among("a\u010De", -1, 101),
            Among("lu\u010De", -1, 117),
            Among("a\u0161e", -1, 104),
            Among("ba\u0161e", 747, 63),
            Among("ga\u0161e", 747, 64),
            Among("ja\u0161e", 747, 61),
            Among("astaja\u0161e", 750, 106),
            Among("istaja\u0161e", 750, 107),
            Among("ostaja\u0161e", 750, 108),
            Among("inja\u0161e", 750, 114),
            Among("ka\u0161e", 747, 62),
            Among("na\u0161e", 747, 60),
            Among("ira\u0161e", 747, 100),
            Among("ura\u0161e", 747, 105),
            Among("ta\u0161e", 747, 59),
            Among("va\u0161e", 747, 65),
            Among("ava\u0161e", 760, 97),
            Among("eva\u0161e", 760, 96),
            Among("iva\u0161e", 760, 98),
            Among("ova\u0161e", 760, 76),
            Among("uva\u0161e", 760, 99),
            Among("a\u010Da\u0161e", 747, 102),
            Among("e\u0161e", -1, 66),
            Among("i\u0161e", -1, 67),
            Among("jeti\u0161e", 768, 118),
            Among("a\u010Di\u0161e", 768, 101),
            Among("lu\u010Di\u0161e", 768, 117),
            Among("ro\u0161i\u0161e", 768, 90),
            Among("o\u0161e", -1, 91),
            Among("astado\u0161e", 773, 110),
            Among("istado\u0161e", 773, 111),
            Among("ostado\u0161e", 773, 112),
            Among("aceg", -1, 124),
            Among("eceg", -1, 125),
            Among("uceg", -1, 126),
            Among("anjijeg", -1, 84),
            Among("enjijeg", -1, 85),
            Among("snjijeg", -1, 122),
            Among("\u0161njijeg", -1, 86),
            Among("kijeg", -1, 95),
            Among("skijeg", 784, 1),
            Among("\u0161kijeg", 784, 2),
            Among("elijeg", -1, 83),
            Among("nijeg", -1, 13),
            Among("osijeg", -1, 123),
            Among("atijeg", -1, 120),
            Among("evitijeg", -1, 92),
            Among("ovitijeg", -1, 93),
            Among("astijeg", -1, 94),
            Among("avijeg", -1, 77),
            Among("evijeg", -1, 78),
            Among("ivijeg", -1, 79),
            Among("ovijeg", -1, 80),
            Among("o\u0161ijeg", -1, 91),
            Among("anjeg", -1, 84),
            Among("enjeg", -1, 85),
            Among("snjeg", -1, 122),
            Among("\u0161njeg", -1, 86),
            Among("keg", -1, 95),
            Among("eleg", -1, 83),
            Among("neg", -1, 13),
            Among("aneg", 805, 10),
            Among("eneg", 805, 87),
            Among("sneg", 805, 159),
            Among("\u0161neg", 805, 88),
            Among("oseg", -1, 123),
            Among("ateg", -1, 120),
            Among("aveg", -1, 77),
            Among("eveg", -1, 78),
            Among("iveg", -1, 79),
            Among("oveg", -1, 80),
            Among("a\u0107eg", -1, 14),
            Among("e\u0107eg", -1, 15),
            Among("u\u0107eg", -1, 16),
            Among("o\u0161eg", -1, 91),
            Among("acog", -1, 124),
            Among("ecog", -1, 125),
            Among("ucog", -1, 126),
            Among("anjog", -1, 84),
            Among("enjog", -1, 85),
            Among("snjog", -1, 122),
            Among("\u0161njog", -1, 86),
            Among("kog", -1, 95),
            Among("skog", 827, 1),
            Among("\u0161kog", 827, 2),
            Among("elog", -1, 83),
            Among("nog", -1, 13),
            Among("cinog", 831, 137),
            Among("\u010Dinog", 831, 89),
            Among("osog", -1, 123),
            Among("atog", -1, 120),
            Among("evitog", -1, 92),
            Among("ovitog", -1, 93),
            Among("astog", -1, 94),
            Among("avog", -1, 77),
            Among("evog", -1, 78),
            Among("ivog", -1, 79),
            Among("ovog", -1, 80),
            Among("a\u0107og", -1, 14),
            Among("e\u0107og", -1, 15),
            Among("u\u0107og", -1, 16),
            Among("o\u0161og", -1, 91),
            Among("ah", -1, 104),
            Among("acah", 847, 128),
            Among("astajah", 847, 106),
            Among("istajah", 847, 107),
            Among("ostajah", 847, 108),
            Among("injah", 847, 114),
            Among("irah", 847, 100),
            Among("urah", 847, 105),
            Among("tah", 847, 113),
            Among("avah", 847, 97),
            Among("evah", 847, 96),
            Among("ivah", 847, 98),
            Among("ovah", 847, 76),
            Among("uvah", 847, 99),
            Among("a\u010Dah", 847, 102),
            Among("ih", -1, 116),
            Among("acih", 862, 124),
            Among("ecih", 862, 125),
            Among("ucih", 862, 126),
            Among("lucih", 865, 121),
            Among("anjijih", 862, 84),
            Among("enjijih", 862, 85),
            Among("snjijih", 862, 122),
            Among("\u0161njijih", 862, 86),
            Among("kijih", 862, 95),
            Among("skijih", 871, 1),
            Among("\u0161kijih", 871, 2),
            Among("elijih", 862, 83),
            Among("nijih", 862, 13),
            Among("osijih", 862, 123),
            Among("atijih", 862, 120),
            Among("evitijih", 862, 92),
            Among("ovitijih", 862, 93),
            Among("astijih", 862, 94),
            Among("avijih", 862, 77),
            Among("evijih", 862, 78),
            Among("ivijih", 862, 79),
            Among("ovijih", 862, 80),
            Among("o\u0161ijih", 862, 91),
            Among("anjih", 862, 84),
            Among("enjih", 862, 85),
            Among("snjih", 862, 122),
            Among("\u0161njih", 862, 86),
            Among("kih", 862, 95),
            Among("skih", 890, 1),
            Among("\u0161kih", 890, 2),
            Among("elih", 862, 83),
            Among("nih", 862, 13),
            Among("cinih", 894, 137),
            Among("\u010Dinih", 894, 89),
            Among("osih", 862, 123),
            Among("rosih", 897, 127),
            Among("atih", 862, 120),
            Among("jetih", 862, 118),
            Among("evitih", 862, 92),
            Among("ovitih", 862, 93),
            Among("astih", 862, 94),
            Among("avih", 862, 77),
            Among("evih", 862, 78),
            Among("ivih", 862, 79),
            Among("ovih", 862, 80),
            Among("a\u0107ih", 862, 14),
            Among("e\u0107ih", 862, 15),
            Among("u\u0107ih", 862, 16),
            Among("a\u010Dih", 862, 101),
            Among("lu\u010Dih", 862, 117),
            Among("o\u0161ih", 862, 91),
            Among("ro\u0161ih", 913, 90),
            Among("astadoh", -1, 110),
            Among("istadoh", -1, 111),
            Among("ostadoh", -1, 112),
            Among("acuh", -1, 124),
            Among("ecuh", -1, 125),
            Among("ucuh", -1, 126),
            Among("a\u0107uh", -1, 14),
            Among("e\u0107uh", -1, 15),
            Among("u\u0107uh", -1, 16),
            Among("aci", -1, 124),
            Among("aceci", -1, 124),
            Among("ieci", -1, 162),
            Among("ajuci", -1, 161),
            Among("irajuci", 927, 155),
            Among("urajuci", 927, 156),
            Among("astajuci", 927, 138),
            Among("istajuci", 927, 139),
            Among("ostajuci", 927, 140),
            Among("avajuci", 927, 144),
            Among("evajuci", 927, 145),
            Among("ivajuci", 927, 146),
            Among("uvajuci", 927, 147),
            Among("ujuci", -1, 157),
            Among("lucujuci", 937, 121),
            Among("irujuci", 937, 155),
            Among("luci", -1, 121),
            Among("nuci", -1, 164),
            Among("etuci", -1, 153),
            Among("astuci", -1, 136),
            Among("gi", -1, 20),
            Among("ugi", 944, 18),
            Among("aji", -1, 109),
            Among("caji", 946, 26),
            Among("laji", 946, 30),
            Among("raji", 946, 31),
            Among("\u0107aji", 946, 28),
            Among("\u010Daji", 946, 27),
            Among("\u0111aji", 946, 29),
            Among("biji", -1, 32),
            Among("ciji", -1, 33),
            Among("diji", -1, 34),
            Among("fiji", -1, 40),
            Among("giji", -1, 39),
            Among("anjiji", -1, 84),
            Among("enjiji", -1, 85),
            Among("snjiji", -1, 122),
            Among("\u0161njiji", -1, 86),
            Among("kiji", -1, 95),
            Among("skiji", 962, 1),
            Among("\u0161kiji", 962, 2),
            Among("liji", -1, 35),
            Among("eliji", 965, 83),
            Among("miji", -1, 37),
            Among("niji", -1, 13),
            Among("ganiji", 968, 9),
            Among("maniji", 968, 6),
            Among("paniji", 968, 7),
            Among("raniji", 968, 8),
            Among("taniji", 968, 5),
            Among("piji", -1, 41),
            Among("riji", -1, 42),
            Among("siji", -1, 43),
            Among("osiji", 976, 123),
            Among("tiji", -1, 44),
            Among("atiji", 978, 120),
            Among("evitiji", 978, 92),
            Among("ovitiji", 978, 93),
            Among("astiji", 978, 94),
            Among("aviji", -1, 77),
            Among("eviji", -1, 78),
            Among("iviji", -1, 79),
            Among("oviji", -1, 80),
            Among("ziji", -1, 45),
            Among("o\u0161iji", -1, 91),
            Among("\u017Eiji", -1, 38),
            Among("anji", -1, 84),
            Among("enji", -1, 85),
            Among("snji", -1, 122),
            Among("\u0161nji", -1, 86),
            Among("ki", -1, 95),
            Among("ski", 994, 1),
            Among("\u0161ki", 994, 2),
            Among("ali", -1, 104),
            Among("acali", 997, 128),
            Among("astajali", 997, 106),
            Among("istajali", 997, 107),
            Among("ostajali", 997, 108),
            Among("ijali", 997, 47),
            Among("injali", 997, 114),
            Among("nali", 997, 46),
            Among("irali", 997, 100),
            Among("urali", 997, 105),
            Among("tali", 997, 113),
            Among("astali", 1007, 110),
            Among("istali", 1007, 111),
            Among("ostali", 1007, 112),
            Among("avali", 997, 97),
            Among("evali", 997, 96),
            Among("ivali", 997, 98),
            Among("ovali", 997, 76),
            Among("uvali", 997, 99),
            Among("a\u010Dali", 997, 102),
            Among("eli", -1, 83),
            Among("ili", -1, 116),
            Among("acili", 1018, 124),
            Among("lucili", 1018, 121),
            Among("nili", 1018, 103),
            Among("rosili", 1018, 127),
            Among("jetili", 1018, 118),
            Among("ozili", 1018, 48),
            Among("a\u010Dili", 1018, 101),
            Among("lu\u010Dili", 1018, 117),
            Among("ro\u0161ili", 1018, 90),
            Among("oli", -1, 50),
            Among("asli", -1, 115),
            Among("nuli", -1, 13),
            Among("rami", -1, 52),
            Among("lemi", -1, 51),
            Among("ni", -1, 13),
            Among("ani", 1033, 10),
            Among("acani", 1034, 128),
            Among("urani", 1034, 105),
            Among("tani", 1034, 113),
            Among("avani", 1034, 97),
            Among("evani", 1034, 96),
            Among("ivani", 1034, 98),
            Among("uvani", 1034, 99),
            Among("a\u010Dani", 1034, 102),
            Among("aceni", 1033, 124),
            Among("luceni", 1033, 121),
            Among("a\u010Deni", 1033, 101),
            Among("lu\u010Deni", 1033, 117),
            Among("ini", 1033, 11),
            Among("cini", 1047, 137),
            Among("\u010Dini", 1047, 89),
            Among("oni", 1033, 12),
            Among("ari", -1, 53),
            Among("dri", -1, 54),
            Among("eri", -1, 55),
            Among("ori", -1, 56),
            Among("basi", -1, 135),
            Among("gasi", -1, 131),
            Among("jasi", -1, 129),
            Among("kasi", -1, 133),
            Among("nasi", -1, 132),
            Among("tasi", -1, 130),
            Among("vasi", -1, 134),
            Among("esi", -1, 152),
            Among("isi", -1, 154),
            Among("osi", -1, 123),
            Among("avsi", -1, 161),
            Among("acavsi", 1065, 128),
            Among("iravsi", 1065, 155),
            Among("tavsi", 1065, 160),
            Among("etavsi", 1068, 153),
            Among("astavsi", 1068, 141),
            Among("istavsi", 1068, 142),
            Among("ostavsi", 1068, 143),
            Among("ivsi", -1, 162),
            Among("nivsi", 1073, 158),
            Among("rosivsi", 1073, 127),
            Among("nuvsi", -1, 164),
            Among("ati", -1, 104),
            Among("acati", 1077, 128),
            Among("astajati", 1077, 106),
            Among("istajati", 1077, 107),
            Among("ostajati", 1077, 108),
            Among("injati", 1077, 114),
            Among("ikati", 1077, 68),
            Among("lati", 1077, 69),
            Among("irati", 1077, 100),
            Among("urati", 1077, 105),
            Among("tati", 1077, 113),
            Among("astati", 1087, 110),
            Among("istati", 1087, 111),
            Among("ostati", 1087, 112),
            Among("avati", 1077, 97),
            Among("evati", 1077, 96),
            Among("ivati", 1077, 98),
            Among("ovati", 1077, 76),
            Among("uvati", 1077, 99),
            Among("a\u010Dati", 1077, 102),
            Among("eti", -1, 70),
            Among("iti", -1, 116),
            Among("aciti", 1098, 124),
            Among("luciti", 1098, 121),
            Among("niti", 1098, 103),
            Among("rositi", 1098, 127),
            Among("jetiti", 1098, 118),
            Among("eviti", 1098, 92),
            Among("oviti", 1098, 93),
            Among("a\u010Diti", 1098, 101),
            Among("lu\u010Diti", 1098, 117),
            Among("ro\u0161iti", 1098, 90),
            Among("asti", -1, 94),
            Among("esti", -1, 71),
            Among("isti", -1, 72),
            Among("ksti", -1, 73),
            Among("osti", -1, 74),
            Among("nuti", -1, 13),
            Among("avi", -1, 77),
            Among("evi", -1, 78),
            Among("ajevi", 1116, 109),
            Among("cajevi", 1117, 26),
            Among("lajevi", 1117, 30),
            Among("rajevi", 1117, 31),
            Among("\u0107ajevi", 1117, 28),
            Among("\u010Dajevi", 1117, 27),
            Among("\u0111ajevi", 1117, 29),
            Among("ivi", -1, 79),
            Among("ovi", -1, 80),
            Among("govi", 1125, 20),
            Among("ugovi", 1126, 17),
            Among("lovi", 1125, 82),
            Among("olovi", 1128, 49),
            Among("movi", 1125, 81),
            Among("onovi", 1125, 12),
            Among("ie\u0107i", -1, 116),
            Among("a\u010De\u0107i", -1, 101),
            Among("aju\u0107i", -1, 104),
            Among("iraju\u0107i", 1134, 100),
            Among("uraju\u0107i", 1134, 105),
            Among("astaju\u0107i", 1134, 106),
            Among("istaju\u0107i", 1134, 107),
            Among("ostaju\u0107i", 1134, 108),
            Among("avaju\u0107i", 1134, 97),
            Among("evaju\u0107i", 1134, 96),
            Among("ivaju\u0107i", 1134, 98),
            Among("uvaju\u0107i", 1134, 99),
            Among("uju\u0107i", -1, 25),
            Among("iruju\u0107i", 1144, 100),
            Among("lu\u010Duju\u0107i", 1144, 117),
            Among("nu\u0107i", -1, 13),
            Among("etu\u0107i", -1, 70),
            Among("astu\u0107i", -1, 115),
            Among("a\u010Di", -1, 101),
            Among("lu\u010Di", -1, 117),
            Among("ba\u0161i", -1, 63),
            Among("ga\u0161i", -1, 64),
            Among("ja\u0161i", -1, 61),
            Among("ka\u0161i", -1, 62),
            Among("na\u0161i", -1, 60),
            Among("ta\u0161i", -1, 59),
            Among("va\u0161i", -1, 65),
            Among("e\u0161i", -1, 66),
            Among("i\u0161i", -1, 67),
            Among("o\u0161i", -1, 91),
            Among("av\u0161i", -1, 104),
            Among("irav\u0161i", 1162, 100),
            Among("tav\u0161i", 1162, 113),
            Among("etav\u0161i", 1164, 70),
            Among("astav\u0161i", 1164, 110),
            Among("istav\u0161i", 1164, 111),
            Among("ostav\u0161i", 1164, 112),
            Among("a\u010Dav\u0161i", 1162, 102),
            Among("iv\u0161i", -1, 116),
            Among("niv\u0161i", 1170, 103),
            Among("ro\u0161iv\u0161i", 1170, 90),
            Among("nuv\u0161i", -1, 13),
            Among("aj", -1, 104),
            Among("uraj", 1174, 105),
            Among("taj", 1174, 113),
            Among("avaj", 1174, 97),
            Among("evaj", 1174, 96),
            Among("ivaj", 1174, 98),
            Among("uvaj", 1174, 99),
            Among("ij", -1, 116),
            Among("acoj", -1, 124),
            Among("ecoj", -1, 125),
            Among("ucoj", -1, 126),
            Among("anjijoj", -1, 84),
            Among("enjijoj", -1, 85),
            Among("snjijoj", -1, 122),
            Among("\u0161njijoj", -1, 86),
            Among("kijoj", -1, 95),
            Among("skijoj", 1189, 1),
            Among("\u0161kijoj", 1189, 2),
            Among("elijoj", -1, 83),
            Among("nijoj", -1, 13),
            Among("osijoj", -1, 123),
            Among("evitijoj", -1, 92),
            Among("ovitijoj", -1, 93),
            Among("astijoj", -1, 94),
            Among("avijoj", -1, 77),
            Among("evijoj", -1, 78),
            Among("ivijoj", -1, 79),
            Among("ovijoj", -1, 80),
            Among("o\u0161ijoj", -1, 91),
            Among("anjoj", -1, 84),
            Among("enjoj", -1, 85),
            Among("snjoj", -1, 122),
            Among("\u0161njoj", -1, 86),
            Among("koj", -1, 95),
            Among("skoj", 1207, 1),
            Among("\u0161koj", 1207, 2),
            Among("aloj", -1, 104),
            Among("eloj", -1, 83),
            Among("noj", -1, 13),
            Among("cinoj", 1212, 137),
            Among("\u010Dinoj", 1212, 89),
            Among("osoj", -1, 123),
            Among("atoj", -1, 120),
            Among("evitoj", -1, 92),
            Among("ovitoj", -1, 93),
            Among("astoj", -1, 94),
            Among("avoj", -1, 77),
            Among("evoj", -1, 78),
            Among("ivoj", -1, 79),
            Among("ovoj", -1, 80),
            Among("a\u0107oj", -1, 14),
            Among("e\u0107oj", -1, 15),
            Among("u\u0107oj", -1, 16),
            Among("o\u0161oj", -1, 91),
            Among("lucuj", -1, 121),
            Among("iruj", -1, 100),
            Among("lu\u010Duj", -1, 117),
            Among("al", -1, 104),
            Among("iral", 1231, 100),
            Among("ural", 1231, 105),
            Among("el", -1, 119),
            Among("il", -1, 116),
            Among("am", -1, 104),
            Among("acam", 1236, 128),
            Among("iram", 1236, 100),
            Among("uram", 1236, 105),
            Among("tam", 1236, 113),
            Among("avam", 1236, 97),
            Among("evam", 1236, 96),
            Among("ivam", 1236, 98),
            Among("uvam", 1236, 99),
            Among("a\u010Dam", 1236, 102),
            Among("em", -1, 119),
            Among("acem", 1246, 124),
            Among("ecem", 1246, 125),
            Among("ucem", 1246, 126),
            Among("astadem", 1246, 110),
            Among("istadem", 1246, 111),
            Among("ostadem", 1246, 112),
            Among("ajem", 1246, 104),
            Among("cajem", 1253, 26),
            Among("lajem", 1253, 30),
            Among("rajem", 1253, 31),
            Among("astajem", 1253, 106),
            Among("istajem", 1253, 107),
            Among("ostajem", 1253, 108),
            Among("\u0107ajem", 1253, 28),
            Among("\u010Dajem", 1253, 27),
            Among("\u0111ajem", 1253, 29),
            Among("ijem", 1246, 116),
            Among("anjijem", 1263, 84),
            Among("enjijem", 1263, 85),
            Among("snjijem", 1263, 123),
            Among("\u0161njijem", 1263, 86),
            Among("kijem", 1263, 95),
            Among("skijem", 1268, 1),
            Among("\u0161kijem", 1268, 2),
            Among("lijem", 1263, 24),
            Among("elijem", 1271, 83),
            Among("nijem", 1263, 13),
            Among("rarijem", 1263, 21),
            Among("sijem", 1263, 23),
            Among("osijem", 1275, 123),
            Among("atijem", 1263, 120),
            Among("evitijem", 1263, 92),
            Among("ovitijem", 1263, 93),
            Among("otijem", 1263, 22),
            Among("astijem", 1263, 94),
            Among("avijem", 1263, 77),
            Among("evijem", 1263, 78),
            Among("ivijem", 1263, 79),
            Among("ovijem", 1263, 80),
            Among("o\u0161ijem", 1263, 91),
            Among("anjem", 1246, 84),
            Among("enjem", 1246, 85),
            Among("injem", 1246, 114),
            Among("snjem", 1246, 122),
            Among("\u0161njem", 1246, 86),
            Among("ujem", 1246, 25),
            Among("lucujem", 1292, 121),
            Among("irujem", 1292, 100),
            Among("lu\u010Dujem", 1292, 117),
            Among("kem", 1246, 95),
            Among("skem", 1296, 1),
            Among("\u0161kem", 1296, 2),
            Among("elem", 1246, 83),
            Among("nem", 1246, 13),
            Among("anem", 1300, 10),
            Among("astanem", 1301, 110),
            Among("istanem", 1301, 111),
            Among("ostanem", 1301, 112),
            Among("enem", 1300, 87),
            Among("snem", 1300, 159),
            Among("\u0161nem", 1300, 88),
            Among("basem", 1246, 135),
            Among("gasem", 1246, 131),
            Among("jasem", 1246, 129),
            Among("kasem", 1246, 133),
            Among("nasem", 1246, 132),
            Among("tasem", 1246, 130),
            Among("vasem", 1246, 134),
            Among("esem", 1246, 152),
            Among("isem", 1246, 154),
            Among("osem", 1246, 123),
            Among("atem", 1246, 120),
            Among("etem", 1246, 70),
            Among("evitem", 1246, 92),
            Among("ovitem", 1246, 93),
            Among("astem", 1246, 94),
            Among("istem", 1246, 151),
            Among("i\u0161tem", 1246, 75),
            Among("avem", 1246, 77),
            Among("evem", 1246, 78),
            Among("ivem", 1246, 79),
            Among("a\u0107em", 1246, 14),
            Among("e\u0107em", 1246, 15),
            Among("u\u0107em", 1246, 16),
            Among("ba\u0161em", 1246, 63),
            Among("ga\u0161em", 1246, 64),
            Among("ja\u0161em", 1246, 61),
            Among("ka\u0161em", 1246, 62),
            Among("na\u0161em", 1246, 60),
            Among("ta\u0161em", 1246, 59),
            Among("va\u0161em", 1246, 65),
            Among("e\u0161em", 1246, 66),
            Among("i\u0161em", 1246, 67),
            Among("o\u0161em", 1246, 91),
            Among("im", -1, 116),
            Among("acim", 1341, 124),
            Among("ecim", 1341, 125),
            Among("ucim", 1341, 126),
            Among("lucim", 1344, 121),
            Among("anjijim", 1341, 84),
            Among("enjijim", 1341, 85),
            Among("snjijim", 1341, 122),
            Among("\u0161njijim", 1341, 86),
            Among("kijim", 1341, 95),
            Among("skijim", 1350, 1),
            Among("\u0161kijim", 1350, 2),
            Among("elijim", 1341, 83),
            Among("nijim", 1341, 13),
            Among("osijim", 1341, 123),
            Among("atijim", 1341, 120),
            Among("evitijim", 1341, 92),
            Among("ovitijim", 1341, 93),
            Among("astijim", 1341, 94),
            Among("avijim", 1341, 77),
            Among("evijim", 1341, 78),
            Among("ivijim", 1341, 79),
            Among("ovijim", 1341, 80),
            Among("o\u0161ijim", 1341, 91),
            Among("anjim", 1341, 84),
            Among("enjim", 1341, 85),
            Among("snjim", 1341, 122),
            Among("\u0161njim", 1341, 86),
            Among("kim", 1341, 95),
            Among("skim", 1369, 1),
            Among("\u0161kim", 1369, 2),
            Among("elim", 1341, 83),
            Among("nim", 1341, 13),
            Among("cinim", 1373, 137),
            Among("\u010Dinim", 1373, 89),
            Among("osim", 1341, 123),
            Among("rosim", 1376, 127),
            Among("atim", 1341, 120),
            Among("jetim", 1341, 118),
            Among("evitim", 1341, 92),
            Among("ovitim", 1341, 93),
            Among("astim", 1341, 94),
            Among("avim", 1341, 77),
            Among("evim", 1341, 78),
            Among("ivim", 1341, 79),
            Among("ovim", 1341, 80),
            Among("a\u0107im", 1341, 14),
            Among("e\u0107im", 1341, 15),
            Among("u\u0107im", 1341, 16),
            Among("a\u010Dim", 1341, 101),
            Among("lu\u010Dim", 1341, 117),
            Among("o\u0161im", 1341, 91),
            Among("ro\u0161im", 1392, 90),
            Among("acom", -1, 124),
            Among("ecom", -1, 125),
            Among("ucom", -1, 126),
            Among("gom", -1, 20),
            Among("logom", 1397, 19),
            Among("ugom", 1397, 18),
            Among("bijom", -1, 32),
            Among("cijom", -1, 33),
            Among("dijom", -1, 34),
            Among("fijom", -1, 40),
            Among("gijom", -1, 39),
            Among("lijom", -1, 35),
            Among("mijom", -1, 37),
            Among("nijom", -1, 36),
            Among("ganijom", 1407, 9),
            Among("manijom", 1407, 6),
            Among("panijom", 1407, 7),
            Among("ranijom", 1407, 8),
            Among("tanijom", 1407, 5),
            Among("pijom", -1, 41),
            Among("rijom", -1, 42),
            Among("sijom", -1, 43),
            Among("tijom", -1, 44),
            Among("zijom", -1, 45),
            Among("\u017Eijom", -1, 38),
            Among("anjom", -1, 84),
            Among("enjom", -1, 85),
            Among("snjom", -1, 122),
            Among("\u0161njom", -1, 86),
            Among("kom", -1, 95),
            Among("skom", 1423, 1),
            Among("\u0161kom", 1423, 2),
            Among("alom", -1, 104),
            Among("ijalom", 1426, 47),
            Among("nalom", 1426, 46),
            Among("elom", -1, 83),
            Among("ilom", -1, 116),
            Among("ozilom", 1430, 48),
            Among("olom", -1, 50),
            Among("ramom", -1, 52),
            Among("lemom", -1, 51),
            Among("nom", -1, 13),
            Among("anom", 1435, 10),
            Among("inom", 1435, 11),
            Among("cinom", 1437, 137),
            Among("aninom", 1437, 10),
            Among("\u010Dinom", 1437, 89),
            Among("onom", 1435, 12),
            Among("arom", -1, 53),
            Among("drom", -1, 54),
            Among("erom", -1, 55),
            Among("orom", -1, 56),
            Among("basom", -1, 135),
            Among("gasom", -1, 131),
            Among("jasom", -1, 129),
            Among("kasom", -1, 133),
            Among("nasom", -1, 132),
            Among("tasom", -1, 130),
            Among("vasom", -1, 134),
            Among("esom", -1, 57),
            Among("isom", -1, 58),
            Among("osom", -1, 123),
            Among("atom", -1, 120),
            Among("ikatom", 1456, 68),
            Among("latom", 1456, 69),
            Among("etom", -1, 70),
            Among("evitom", -1, 92),
            Among("ovitom", -1, 93),
            Among("astom", -1, 94),
            Among("estom", -1, 71),
            Among("istom", -1, 72),
            Among("kstom", -1, 73),
            Among("ostom", -1, 74),
            Among("avom", -1, 77),
            Among("evom", -1, 78),
            Among("ivom", -1, 79),
            Among("ovom", -1, 80),
            Among("lovom", 1470, 82),
            Among("movom", 1470, 81),
            Among("stvom", -1, 3),
            Among("\u0161tvom", -1, 4),
            Among("a\u0107om", -1, 14),
            Among("e\u0107om", -1, 15),
            Among("u\u0107om", -1, 16),
            Among("ba\u0161om", -1, 63),
            Among("ga\u0161om", -1, 64),
            Among("ja\u0161om", -1, 61),
            Among("ka\u0161om", -1, 62),
            Among("na\u0161om", -1, 60),
            Among("ta\u0161om", -1, 59),
            Among("va\u0161om", -1, 65),
            Among("e\u0161om", -1, 66),
            Among("i\u0161om", -1, 67),
            Among("o\u0161om", -1, 91),
            Among("an", -1, 104),
            Among("acan", 1488, 128),
            Among("iran", 1488, 100),
            Among("uran", 1488, 105),
            Among("tan", 1488, 113),
            Among("avan", 1488, 97),
            Among("evan", 1488, 96),
            Among("ivan", 1488, 98),
            Among("uvan", 1488, 99),
            Among("a\u010Dan", 1488, 102),
            Among("acen", -1, 124),
            Among("lucen", -1, 121),
            Among("a\u010Den", -1, 101),
            Among("lu\u010Den", -1, 117),
            Among("anin", -1, 10),
            Among("ao", -1, 104),
            Among("acao", 1503, 128),
            Among("astajao", 1503, 106),
            Among("istajao", 1503, 107),
            Among("ostajao", 1503, 108),
            Among("injao", 1503, 114),
            Among("irao", 1503, 100),
            Among("urao", 1503, 105),
            Among("tao", 1503, 113),
            Among("astao", 1511, 110),
            Among("istao", 1511, 111),
            Among("ostao", 1511, 112),
            Among("avao", 1503, 97),
            Among("evao", 1503, 96),
            Among("ivao", 1503, 98),
            Among("ovao", 1503, 76),
            Among("uvao", 1503, 99),
            Among("a\u010Dao", 1503, 102),
            Among("go", -1, 20),
            Among("ugo", 1521, 18),
            Among("io", -1, 116),
            Among("acio", 1523, 124),
            Among("lucio", 1523, 121),
            Among("lio", 1523, 24),
            Among("nio", 1523, 103),
            Among("rario", 1523, 21),
            Among("sio", 1523, 23),
            Among("rosio", 1529, 127),
            Among("jetio", 1523, 118),
            Among("otio", 1523, 22),
            Among("a\u010Dio", 1523, 101),
            Among("lu\u010Dio", 1523, 117),
            Among("ro\u0161io", 1523, 90),
            Among("bijo", -1, 32),
            Among("cijo", -1, 33),
            Among("dijo", -1, 34),
            Among("fijo", -1, 40),
            Among("gijo", -1, 39),
            Among("lijo", -1, 35),
            Among("mijo", -1, 37),
            Among("nijo", -1, 36),
            Among("pijo", -1, 41),
            Among("rijo", -1, 42),
            Among("sijo", -1, 43),
            Among("tijo", -1, 44),
            Among("zijo", -1, 45),
            Among("\u017Eijo", -1, 38),
            Among("anjo", -1, 84),
            Among("enjo", -1, 85),
            Among("snjo", -1, 122),
            Among("\u0161njo", -1, 86),
            Among("ko", -1, 95),
            Among("sko", 1554, 1),
            Among("\u0161ko", 1554, 2),
            Among("alo", -1, 104),
            Among("acalo", 1557, 128),
            Among("astajalo", 1557, 106),
            Among("istajalo", 1557, 107),
            Among("ostajalo", 1557, 108),
            Among("ijalo", 1557, 47),
            Among("injalo", 1557, 114),
            Among("nalo", 1557, 46),
            Among("iralo", 1557, 100),
            Among("uralo", 1557, 105),
            Among("talo", 1557, 113),
            Among("astalo", 1567, 110),
            Among("istalo", 1567, 111),
            Among("ostalo", 1567, 112),
            Among("avalo", 1557, 97),
            Among("evalo", 1557, 96),
            Among("ivalo", 1557, 98),
            Among("ovalo", 1557, 76),
            Among("uvalo", 1557, 99),
            Among("a\u010Dalo", 1557, 102),
            Among("elo", -1, 83),
            Among("ilo", -1, 116),
            Among("acilo", 1578, 124),
            Among("lucilo", 1578, 121),
            Among("nilo", 1578, 103),
            Among("rosilo", 1578, 127),
            Among("jetilo", 1578, 118),
            Among("a\u010Dilo", 1578, 101),
            Among("lu\u010Dilo", 1578, 117),
            Among("ro\u0161ilo", 1578, 90),
            Among("aslo", -1, 115),
            Among("nulo", -1, 13),
            Among("amo", -1, 104),
            Among("acamo", 1589, 128),
            Among("ramo", 1589, 52),
            Among("iramo", 1591, 100),
            Among("uramo", 1591, 105),
            Among("tamo", 1589, 113),
            Among("avamo", 1589, 97),
            Among("evamo", 1589, 96),
            Among("ivamo", 1589, 98),
            Among("uvamo", 1589, 99),
            Among("a\u010Damo", 1589, 102),
            Among("emo", -1, 119),
            Among("astademo", 1600, 110),
            Among("istademo", 1600, 111),
            Among("ostademo", 1600, 112),
            Among("astajemo", 1600, 106),
            Among("istajemo", 1600, 107),
            Among("ostajemo", 1600, 108),
            Among("ijemo", 1600, 116),
            Among("injemo", 1600, 114),
            Among("ujemo", 1600, 25),
            Among("lucujemo", 1609, 121),
            Among("irujemo", 1609, 100),
            Among("lu\u010Dujemo", 1609, 117),
            Among("lemo", 1600, 51),
            Among("nemo", 1600, 13),
            Among("astanemo", 1614, 110),
            Among("istanemo", 1614, 111),
            Among("ostanemo", 1614, 112),
            Among("etemo", 1600, 70),
            Among("astemo", 1600, 115),
            Among("imo", -1, 116),
            Among("acimo", 1620, 124),
            Among("lucimo", 1620, 121),
            Among("nimo", 1620, 13),
            Among("astanimo", 1623, 110),
            Among("istanimo", 1623, 111),
            Among("ostanimo", 1623, 112),
            Among("rosimo", 1620, 127),
            Among("etimo", 1620, 70),
            Among("jetimo", 1628, 118),
            Among("astimo", 1620, 115),
            Among("a\u010Dimo", 1620, 101),
            Among("lu\u010Dimo", 1620, 117),
            Among("ro\u0161imo", 1620, 90),
            Among("ajmo", -1, 104),
            Among("urajmo", 1634, 105),
            Among("tajmo", 1634, 113),
            Among("astajmo", 1636, 106),
            Among("istajmo", 1636, 107),
            Among("ostajmo", 1636, 108),
            Among("avajmo", 1634, 97),
            Among("evajmo", 1634, 96),
            Among("ivajmo", 1634, 98),
            Among("uvajmo", 1634, 99),
            Among("ijmo", -1, 116),
            Among("ujmo", -1, 25),
            Among("lucujmo", 1645, 121),
            Among("irujmo", 1645, 100),
            Among("lu\u010Dujmo", 1645, 117),
            Among("asmo", -1, 104),
            Among("acasmo", 1649, 128),
            Among("astajasmo", 1649, 106),
            Among("istajasmo", 1649, 107),
            Among("ostajasmo", 1649, 108),
            Among("injasmo", 1649, 114),
            Among("irasmo", 1649, 100),
            Among("urasmo", 1649, 105),
            Among("tasmo", 1649, 113),
            Among("avasmo", 1649, 97),
            Among("evasmo", 1649, 96),
            Among("ivasmo", 1649, 98),
            Among("ovasmo", 1649, 76),
            Among("uvasmo", 1649, 99),
            Among("a\u010Dasmo", 1649, 102),
            Among("ismo", -1, 116),
            Among("acismo", 1664, 124),
            Among("lucismo", 1664, 121),
            Among("nismo", 1664, 103),
            Among("rosismo", 1664, 127),
            Among("jetismo", 1664, 118),
            Among("a\u010Dismo", 1664, 101),
            Among("lu\u010Dismo", 1664, 117),
            Among("ro\u0161ismo", 1664, 90),
            Among("astadosmo", -1, 110),
            Among("istadosmo", -1, 111),
            Among("ostadosmo", -1, 112),
            Among("nusmo", -1, 13),
            Among("no", -1, 13),
            Among("ano", 1677, 104),
            Among("acano", 1678, 128),
            Among("urano", 1678, 105),
            Among("tano", 1678, 113),
            Among("avano", 1678, 97),
            Among("evano", 1678, 96),
            Among("ivano", 1678, 98),
            Among("uvano", 1678, 99),
            Among("a\u010Dano", 1678, 102),
            Among("aceno", 1677, 124),
            Among("luceno", 1677, 121),
            Among("a\u010Deno", 1677, 101),
            Among("lu\u010Deno", 1677, 117),
            Among("ino", 1677, 11),
            Among("cino", 1691, 137),
            Among("\u010Dino", 1691, 89),
            Among("ato", -1, 120),
            Among("ikato", 1694, 68),
            Among("lato", 1694, 69),
            Among("eto", -1, 70),
            Among("evito", -1, 92),
            Among("ovito", -1, 93),
            Among("asto", -1, 94),
            Among("esto", -1, 71),
            Among("isto", -1, 72),
            Among("ksto", -1, 73),
            Among("osto", -1, 74),
            Among("nuto", -1, 13),
            Among("nuo", -1, 13),
            Among("avo", -1, 77),
            Among("evo", -1, 78),
            Among("ivo", -1, 79),
            Among("ovo", -1, 80),
            Among("stvo", -1, 3),
            Among("\u0161tvo", -1, 4),
            Among("as", -1, 161),
            Among("acas", 1713, 128),
            Among("iras", 1713, 155),
            Among("uras", 1713, 156),
            Among("tas", 1713, 160),
            Among("avas", 1713, 144),
            Among("evas", 1713, 145),
            Among("ivas", 1713, 146),
            Among("uvas", 1713, 147),
            Among("es", -1, 163),
            Among("astades", 1722, 141),
            Among("istades", 1722, 142),
            Among("ostades", 1722, 143),
            Among("astajes", 1722, 138),
            Among("istajes", 1722, 139),
            Among("ostajes", 1722, 140),
            Among("ijes", 1722, 162),
            Among("injes", 1722, 150),
            Among("ujes", 1722, 157),
            Among("lucujes", 1731, 121),
            Among("irujes", 1731, 155),
            Among("nes", 1722, 164),
            Among("astanes", 1734, 141),
            Among("istanes", 1734, 142),
            Among("ostanes", 1734, 143),
            Among("etes", 1722, 153),
            Among("astes", 1722, 136),
            Among("is", -1, 162),
            Among("acis", 1740, 124),
            Among("lucis", 1740, 121),
            Among("nis", 1740, 158),
            Among("rosis", 1740, 127),
            Among("jetis", 1740, 149),
            Among("at", -1, 104),
            Among("acat", 1746, 128),
            Among("astajat", 1746, 106),
            Among("istajat", 1746, 107),
            Among("ostajat", 1746, 108),
            Among("injat", 1746, 114),
            Among("irat", 1746, 100),
            Among("urat", 1746, 105),
            Among("tat", 1746, 113),
            Among("astat", 1754, 110),
            Among("istat", 1754, 111),
            Among("ostat", 1754, 112),
            Among("avat", 1746, 97),
            Among("evat", 1746, 96),
            Among("ivat", 1746, 98),
            Among("irivat", 1760, 100),
            Among("ovat", 1746, 76),
            Among("uvat", 1746, 99),
            Among("a\u010Dat", 1746, 102),
            Among("it", -1, 116),
            Among("acit", 1765, 124),
            Among("lucit", 1765, 121),
            Among("rosit", 1765, 127),
            Among("jetit", 1765, 118),
            Among("a\u010Dit", 1765, 101),
            Among("lu\u010Dit", 1765, 117),
            Among("ro\u0161it", 1765, 90),
            Among("nut", -1, 13),
            Among("astadu", -1, 110),
            Among("istadu", -1, 111),
            Among("ostadu", -1, 112),
            Among("gu", -1, 20),
            Among("logu", 1777, 19),
            Among("ugu", 1777, 18),
            Among("ahu", -1, 104),
            Among("acahu", 1780, 128),
            Among("astajahu", 1780, 106),
            Among("istajahu", 1780, 107),
            Among("ostajahu", 1780, 108),
            Among("injahu", 1780, 114),
            Among("irahu", 1780, 100),
            Among("urahu", 1780, 105),
            Among("avahu", 1780, 97),
            Among("evahu", 1780, 96),
            Among("ivahu", 1780, 98),
            Among("ovahu", 1780, 76),
            Among("uvahu", 1780, 99),
            Among("a\u010Dahu", 1780, 102),
            Among("aju", -1, 104),
            Among("caju", 1794, 26),
            Among("acaju", 1795, 128),
            Among("laju", 1794, 30),
            Among("raju", 1794, 31),
            Among("iraju", 1798, 100),
            Among("uraju", 1798, 105),
            Among("taju", 1794, 113),
            Among("astaju", 1801, 106),
            Among("istaju", 1801, 107),
            Among("ostaju", 1801, 108),
            Among("avaju", 1794, 97),
            Among("evaju", 1794, 96),
            Among("ivaju", 1794, 98),
            Among("uvaju", 1794, 99),
            Among("\u0107aju", 1794, 28),
            Among("\u010Daju", 1794, 27),
            Among("a\u010Daju", 1810, 102),
            Among("\u0111aju", 1794, 29),
            Among("iju", -1, 116),
            Among("biju", 1813, 32),
            Among("ciju", 1813, 33),
            Among("diju", 1813, 34),
            Among("fiju", 1813, 40),
            Among("giju", 1813, 39),
            Among("anjiju", 1813, 84),
            Among("enjiju", 1813, 85),
            Among("snjiju", 1813, 122),
            Among("\u0161njiju", 1813, 86),
            Among("kiju", 1813, 95),
            Among("liju", 1813, 24),
            Among("eliju", 1824, 83),
            Among("miju", 1813, 37),
            Among("niju", 1813, 13),
            Among("ganiju", 1827, 9),
            Among("maniju", 1827, 6),
            Among("paniju", 1827, 7),
            Among("raniju", 1827, 8),
            Among("taniju", 1827, 5),
            Among("piju", 1813, 41),
            Among("riju", 1813, 42),
            Among("rariju", 1834, 21),
            Among("siju", 1813, 23),
            Among("osiju", 1836, 123),
            Among("tiju", 1813, 44),
            Among("atiju", 1838, 120),
            Among("otiju", 1838, 22),
            Among("aviju", 1813, 77),
            Among("eviju", 1813, 78),
            Among("iviju", 1813, 79),
            Among("oviju", 1813, 80),
            Among("ziju", 1813, 45),
            Among("o\u0161iju", 1813, 91),
            Among("\u017Eiju", 1813, 38),
            Among("anju", -1, 84),
            Among("enju", -1, 85),
            Among("snju", -1, 122),
            Among("\u0161nju", -1, 86),
            Among("uju", -1, 25),
            Among("lucuju", 1852, 121),
            Among("iruju", 1852, 100),
            Among("lu\u010Duju", 1852, 117),
            Among("ku", -1, 95),
            Among("sku", 1856, 1),
            Among("\u0161ku", 1856, 2),
            Among("alu", -1, 104),
            Among("ijalu", 1859, 47),
            Among("nalu", 1859, 46),
            Among("elu", -1, 83),
            Among("ilu", -1, 116),
            Among("ozilu", 1863, 48),
            Among("olu", -1, 50),
            Among("ramu", -1, 52),
            Among("acemu", -1, 124),
            Among("ecemu", -1, 125),
            Among("ucemu", -1, 126),
            Among("anjijemu", -1, 84),
            Among("enjijemu", -1, 85),
            Among("snjijemu", -1, 122),
            Among("\u0161njijemu", -1, 86),
            Among("kijemu", -1, 95),
            Among("skijemu", 1874, 1),
            Among("\u0161kijemu", 1874, 2),
            Among("elijemu", -1, 83),
            Among("nijemu", -1, 13),
            Among("osijemu", -1, 123),
            Among("atijemu", -1, 120),
            Among("evitijemu", -1, 92),
            Among("ovitijemu", -1, 93),
            Among("astijemu", -1, 94),
            Among("avijemu", -1, 77),
            Among("evijemu", -1, 78),
            Among("ivijemu", -1, 79),
            Among("ovijemu", -1, 80),
            Among("o\u0161ijemu", -1, 91),
            Among("anjemu", -1, 84),
            Among("enjemu", -1, 85),
            Among("snjemu", -1, 122),
            Among("\u0161njemu", -1, 86),
            Among("kemu", -1, 95),
            Among("skemu", 1893, 1),
            Among("\u0161kemu", 1893, 2),
            Among("lemu", -1, 51),
            Among("elemu", 1896, 83),
            Among("nemu", -1, 13),
            Among("anemu", 1898, 10),
            Among("enemu", 1898, 87),
            Among("snemu", 1898, 159),
            Among("\u0161nemu", 1898, 88),
            Among("osemu", -1, 123),
            Among("atemu", -1, 120),
            Among("evitemu", -1, 92),
            Among("ovitemu", -1, 93),
            Among("astemu", -1, 94),
            Among("avemu", -1, 77),
            Among("evemu", -1, 78),
            Among("ivemu", -1, 79),
            Among("ovemu", -1, 80),
            Among("a\u0107emu", -1, 14),
            Among("e\u0107emu", -1, 15),
            Among("u\u0107emu", -1, 16),
            Among("o\u0161emu", -1, 91),
            Among("acomu", -1, 124),
            Among("ecomu", -1, 125),
            Among("ucomu", -1, 126),
            Among("anjomu", -1, 84),
            Among("enjomu", -1, 85),
            Among("snjomu", -1, 122),
            Among("\u0161njomu", -1, 86),
            Among("komu", -1, 95),
            Among("skomu", 1923, 1),
            Among("\u0161komu", 1923, 2),
            Among("elomu", -1, 83),
            Among("nomu", -1, 13),
            Among("cinomu", 1927, 137),
            Among("\u010Dinomu", 1927, 89),
            Among("osomu", -1, 123),
            Among("atomu", -1, 120),
            Among("evitomu", -1, 92),
            Among("ovitomu", -1, 93),
            Among("astomu", -1, 94),
            Among("avomu", -1, 77),
            Among("evomu", -1, 78),
            Among("ivomu", -1, 79),
            Among("ovomu", -1, 80),
            Among("a\u0107omu", -1, 14),
            Among("e\u0107omu", -1, 15),
            Among("u\u0107omu", -1, 16),
            Among("o\u0161omu", -1, 91),
            Among("nu", -1, 13),
            Among("anu", 1943, 10),
            Among("astanu", 1944, 110),
            Among("istanu", 1944, 111),
            Among("ostanu", 1944, 112),
            Among("inu", 1943, 11),
            Among("cinu", 1948, 137),
            Among("aninu", 1948, 10),
            Among("\u010Dinu", 1948, 89),
            Among("onu", 1943, 12),
            Among("aru", -1, 53),
            Among("dru", -1, 54),
            Among("eru", -1, 55),
            Among("oru", -1, 56),
            Among("basu", -1, 135),
            Among("gasu", -1, 131),
            Among("jasu", -1, 129),
            Among("kasu", -1, 133),
            Among("nasu", -1, 132),
            Among("tasu", -1, 130),
            Among("vasu", -1, 134),
            Among("esu", -1, 57),
            Among("isu", -1, 58),
            Among("osu", -1, 123),
            Among("atu", -1, 120),
            Among("ikatu", 1967, 68),
            Among("latu", 1967, 69),
            Among("etu", -1, 70),
            Among("evitu", -1, 92),
            Among("ovitu", -1, 93),
            Among("astu", -1, 94),
            Among("estu", -1, 71),
            Among("istu", -1, 72),
            Among("kstu", -1, 73),
            Among("ostu", -1, 74),
            Among("i\u0161tu", -1, 75),
            Among("avu", -1, 77),
            Among("evu", -1, 78),
            Among("ivu", -1, 79),
            Among("ovu", -1, 80),
            Among("lovu", 1982, 82),
            Among("movu", 1982, 81),
            Among("stvu", -1, 3),
            Among("\u0161tvu", -1, 4),
            Among("ba\u0161u", -1, 63),
            Among("ga\u0161u", -1, 64),
            Among("ja\u0161u", -1, 61),
            Among("ka\u0161u", -1, 62),
            Among("na\u0161u", -1, 60),
            Among("ta\u0161u", -1, 59),
            Among("va\u0161u", -1, 65),
            Among("e\u0161u", -1, 66),
            Among("i\u0161u", -1, 67),
            Among("o\u0161u", -1, 91),
            Among("avav", -1, 97),
            Among("evav", -1, 96),
            Among("ivav", -1, 98),
            Among("uvav", -1, 99),
            Among("kov", -1, 95),
            Among("a\u0161", -1, 104),
            Among("ira\u0161", 2002, 100),
            Among("ura\u0161", 2002, 105),
            Among("ta\u0161", 2002, 113),
            Among("ava\u0161", 2002, 97),
            Among("eva\u0161", 2002, 96),
            Among("iva\u0161", 2002, 98),
            Among("uva\u0161", 2002, 99),
            Among("a\u010Da\u0161", 2002, 102),
            Among("e\u0161", -1, 119),
            Among("astade\u0161", 2011, 110),
            Among("istade\u0161", 2011, 111),
            Among("ostade\u0161", 2011, 112),
            Among("astaje\u0161", 2011, 106),
            Among("istaje\u0161", 2011, 107),
            Among("ostaje\u0161", 2011, 108),
            Among("ije\u0161", 2011, 116),
            Among("inje\u0161", 2011, 114),
            Among("uje\u0161", 2011, 25),
            Among("iruje\u0161", 2020, 100),
            Among("lu\u010Duje\u0161", 2020, 117),
            Among("ne\u0161", 2011, 13),
            Among("astane\u0161", 2023, 110),
            Among("istane\u0161", 2023, 111),
            Among("ostane\u0161", 2023, 112),
            Among("ete\u0161", 2011, 70),
            Among("aste\u0161", 2011, 115),
            Among("i\u0161", -1, 116),
            Among("ni\u0161", 2029, 103),
            Among("jeti\u0161", 2029, 118),
            Among("a\u010Di\u0161", 2029, 101),
            Among("lu\u010Di\u0161", 2029, 117),
            Among("ro\u0161i\u0161", 2029, 90),
        )

        val A_3 = arrayOf(
            Among("a", -1, 1),
            Among("oga", 0, 1),
            Among("ama", 0, 1),
            Among("ima", 0, 1),
            Among("ena", 0, 1),
            Among("e", -1, 1),
            Among("og", -1, 1),
            Among("anog", 6, 1),
            Among("enog", 6, 1),
            Among("anih", -1, 1),
            Among("enih", -1, 1),
            Among("i", -1, 1),
            Among("ani", 11, 1),
            Among("eni", 11, 1),
            Among("anoj", -1, 1),
            Among("enoj", -1, 1),
            Among("anim", -1, 1),
            Among("enim", -1, 1),
            Among("om", -1, 1),
            Among("enom", 18, 1),
            Among("o", -1, 1),
            Among("ano", 20, 1),
            Among("eno", 20, 1),
            Among("ost", -1, 1),
            Among("u", -1, 1),
            Among("enu", 24, 1),
        )

        val G_V = charArrayOf(17.toChar(), 65.toChar(), 16.toChar())

        val G_SA = charArrayOf(65.toChar(), 4.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 4.toChar(), 0.toChar(), 0.toChar(), 128.toChar())

        val G_CA = charArrayOf(119.toChar(), 95.toChar(), 23.toChar(), 1.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 32.toChar(), 136.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 128.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 16.toChar())

        val G_RG = charArrayOf(1.toChar())
    }
}

/**
 * Normalizes Serbian Cyrillic and Latin characters to ASCII ("bald") Latin, converting digraphs
 * (`đ`/`ђ` -> `dj`, `љ` -> `lj`, `њ` -> `nj`, `џ` -> `dz`) and stripping diacritics, matching
 * Apache Lucene's `SerbianNormalizationFilter`. Expects lowercased input.
 */
public object SerbianNormalizationFilter : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val normalized = normalize(token.term)
        if (normalized === token.term) token else token.copy(term = normalized)
    }

    internal fun normalize(word: String): String {
        var out: StringBuilder? = null
        for (i in word.indices) {
            val c = word[i]
            val mapped: String? = when (c) {
                'а' -> "a"
                'б' -> "b"
                'в' -> "v"
                'г' -> "g"
                'д' -> "d"
                'ђ', 'đ' -> "dj"
                'е' -> "e"
                'ж', 'з', 'ž' -> "z"
                'и' -> "i"
                'ј' -> "j"
                'к' -> "k"
                'л' -> "l"
                'љ' -> "lj"
                'м' -> "m"
                'н' -> "n"
                'њ' -> "nj"
                'о' -> "o"
                'п' -> "p"
                'р' -> "r"
                'с' -> "s"
                'т' -> "t"
                'ћ', 'ц', 'ч', 'č', 'ć' -> "c"
                'у' -> "u"
                'ф' -> "f"
                'х' -> "h"
                'џ' -> "dz"
                'ш', 'š' -> "s"
                else -> null
            }
            if (mapped != null) {
                val sb = out ?: StringBuilder(word.length).also {
                    it.append(word, 0, i)
                    out = it
                }
                sb.append(mapped)
            } else {
                out?.append(c)
            }
        }
        return out?.toString() ?: word
    }
}

/**
 * Normalizes Serbian Cyrillic to standard Latin (preserving diacritics such as `č`, `ć`, `đ`,
 * `š`, `ž`, and expanding `љ` -> `lj`, `њ` -> `nj`, `џ` -> `dž`), matching Apache Lucene's
 * `SerbianNormalizationRegularFilter`. Expects lowercased input.
 */
public object SerbianNormalizationRegularFilter : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val normalized = normalize(token.term)
        if (normalized === token.term) token else token.copy(term = normalized)
    }

    internal fun normalize(word: String): String {
        var out: StringBuilder? = null
        for (i in word.indices) {
            val c = word[i]
            val mapped: String? = when (c) {
                'а' -> "a"
                'б' -> "b"
                'в' -> "v"
                'г' -> "g"
                'д' -> "d"
                'ђ' -> "đ"
                'е' -> "e"
                'ж' -> "ž"
                'з' -> "z"
                'и' -> "i"
                'ј' -> "j"
                'к' -> "k"
                'л' -> "l"
                'љ' -> "lj"
                'м' -> "m"
                'н' -> "n"
                'њ' -> "nj"
                'о' -> "o"
                'п' -> "p"
                'р' -> "r"
                'с' -> "s"
                'т' -> "t"
                'ћ' -> "ć"
                'у' -> "u"
                'ф' -> "f"
                'х' -> "h"
                'ц' -> "c"
                'ч' -> "č"
                'џ' -> "dž"
                'ш' -> "š"
                else -> null
            }
            if (mapped != null) {
                val sb = out ?: StringBuilder(word.length).also {
                    it.append(word, 0, i)
                    out = it
                }
                sb.append(mapped)
            } else {
                out?.append(c)
            }
        }
        return out?.toString() ?: word
    }
}

/**
 * Snowball stemmer filter for Serbian matching Apache Lucene's
 * `SnowballFilter(SerbianStemmer)`.
 */
public class SerbianStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private val stemmer = SerbianSnowballStemmer()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemmer.stemWord(token.term))
    }
}

/**
 * Serbian [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [SerbianStemFilter] -> [SerbianNormalizationFilter], matching Apache Lucene's `SerbianAnalyzer`.
 */
public class SerbianAnalyzer(
    private val stopWords: Set<String> = SerbianStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        SerbianStemFilter(stemExclusions),
        SerbianNormalizationFilter,
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [SerbianAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = SerbianStopWords
    }
}
