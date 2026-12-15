package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.charCount
import com.oddlyclever.kucene.codePointAt

/**
 * Default Turkish stop words matching Apache Lucene's `TurkishAnalyzer.getDefaultStopSet()`.
 */
public val TurkishStopWords: Set<String> = setOf(
    "acaba", "altmış", "altı", "ama", "ancak", "arada", "aslında", "ayrıca", "bana", "bazı",
    "belki", "ben", "benden", "beni", "benim", "beri", "beş", "bile", "bin", "bir", "birçok",
    "biri", "birkaç", "birkez", "birşey", "birşeyi", "biz", "bize", "bizden", "bizi", "bizim",
    "böyle", "böylece", "bu", "buna", "bunda", "bundan", "bunlar", "bunları", "bunların", "bunu",
    "bunun", "burada", "çok", "çünkü", "da", "daha", "dahi", "de", "defa", "değil", "diğer", "diye",
    "doksan", "dokuz", "dolayı", "dolayısıyla", "dört", "edecek", "eden", "ederek", "edilecek",
    "ediliyor", "edilmesi", "ediyor", "eğer", "elli", "en", "etmesi", "etti", "ettiği", "ettiğini",
    "gibi", "göre", "halen", "hangi", "hatta", "hem", "henüz", "hep", "hepsi", "her", "herhangi",
    "herkesin", "hiç", "hiçbir", "için", "iki", "ile", "ilgili", "ise", "işte", "itibaren",
    "itibariyle", "kadar", "karşın", "katrilyon", "kendi", "kendilerine", "kendini", "kendisi",
    "kendisine", "kendisini", "kez", "ki", "kim", "kimden", "kime", "kimi", "kimse", "kırk",
    "milyar", "milyon", "mu", "mü", "mı", "nasıl", "ne", "neden", "nedenle", "nerde", "nerede",
    "nereye", "niye", "niçin", "o", "olan", "olarak", "oldu", "olduğu", "olduğunu", "olduklarını",
    "olmadı", "olmadığı", "olmak", "olması", "olmayan", "olmaz", "olsa", "olsun", "olup", "olur",
    "olursa", "oluyor", "on", "ona", "ondan", "onlar", "onlardan", "onları", "onların", "onu",
    "onun", "otuz", "oysa", "öyle", "pek", "rağmen", "sadece", "sanki", "sekiz", "seksen", "sen",
    "senden", "seni", "senin", "siz", "sizden", "sizi", "sizin", "şey", "şeyden", "şeyi", "şeyler",
    "şöyle", "şu", "şuna", "şunda", "şundan", "şunları", "şunu", "tarafından", "trilyon", "tüm",
    "üç", "üzere", "var", "vardı", "ve", "veya", "ya", "yani", "yapacak", "yapılan", "yapılması",
    "yapıyor", "yapmak", "yaptı", "yaptığı", "yaptığını", "yaptıkları", "yedi", "yerine", "yetmiş",
    "yine", "yirmi", "yoksa", "yüz", "zaten",
)

internal class TurkishSnowballStemmer : SnowballProgram() {
    private var bContinueStemmingNounSuffixes = false

    private fun checkVowelHarmony(): Boolean {
        var v_1 = limit - cursor
        golab0@ while (true) {
            var v_2 = limit - cursor
            lab1@ do {
                if (!(inGroupingB(G_VOWEL, 97, 305))) {
                    break@lab1
                }
                cursor = limit - v_2
                break@golab0
            } while (false)
            cursor = limit - v_2
            if (cursor <= limitBackward) {
                return false
            }
            cursor--
        }
        lab2@ do {
            var v_3 = limit - cursor
            lab3@ do {
                if (!(eqSB("a"))) {
                    break@lab3
                }
                golab4@ while (true) {
                    var v_4 = limit - cursor
                    lab5@ do {
                        if (!(inGroupingB(G_VOWEL1, 97, 305))) {
                            break@lab5
                        }
                        cursor = limit - v_4
                        break@golab4
                    } while (false)
                    cursor = limit - v_4
                    if (cursor <= limitBackward) {
                        break@lab3
                    }
                    cursor--
                }
                break@lab2
            } while (false)
            cursor = limit - v_3
            lab6@ do {
                if (!(eqSB("e"))) {
                    break@lab6
                }
                golab7@ while (true) {
                    var v_5 = limit - cursor
                    lab8@ do {
                        if (!(inGroupingB(G_VOWEL2, 101, 252))) {
                            break@lab8
                        }
                        cursor = limit - v_5
                        break@golab7
                    } while (false)
                    cursor = limit - v_5
                    if (cursor <= limitBackward) {
                        break@lab6
                    }
                    cursor--
                }
                break@lab2
            } while (false)
            cursor = limit - v_3
            lab9@ do {
                if (!(eqSB("\u0131"))) {
                    break@lab9
                }
                golab10@ while (true) {
                    var v_6 = limit - cursor
                    lab11@ do {
                        if (!(inGroupingB(G_VOWEL3, 97, 305))) {
                            break@lab11
                        }
                        cursor = limit - v_6
                        break@golab10
                    } while (false)
                    cursor = limit - v_6
                    if (cursor <= limitBackward) {
                        break@lab9
                    }
                    cursor--
                }
                break@lab2
            } while (false)
            cursor = limit - v_3
            lab12@ do {
                if (!(eqSB("i"))) {
                    break@lab12
                }
                golab13@ while (true) {
                    var v_7 = limit - cursor
                    lab14@ do {
                        if (!(inGroupingB(G_VOWEL4, 101, 105))) {
                            break@lab14
                        }
                        cursor = limit - v_7
                        break@golab13
                    } while (false)
                    cursor = limit - v_7
                    if (cursor <= limitBackward) {
                        break@lab12
                    }
                    cursor--
                }
                break@lab2
            } while (false)
            cursor = limit - v_3
            lab15@ do {
                if (!(eqSB("o"))) {
                    break@lab15
                }
                golab16@ while (true) {
                    var v_8 = limit - cursor
                    lab17@ do {
                        if (!(inGroupingB(G_VOWEL5, 111, 117))) {
                            break@lab17
                        }
                        cursor = limit - v_8
                        break@golab16
                    } while (false)
                    cursor = limit - v_8
                    if (cursor <= limitBackward) {
                        break@lab15
                    }
                    cursor--
                }
                break@lab2
            } while (false)
            cursor = limit - v_3
            lab18@ do {
                if (!(eqSB("\u00F6"))) {
                    break@lab18
                }
                golab19@ while (true) {
                    var v_9 = limit - cursor
                    lab20@ do {
                        if (!(inGroupingB(G_VOWEL6, 246, 252))) {
                            break@lab20
                        }
                        cursor = limit - v_9
                        break@golab19
                    } while (false)
                    cursor = limit - v_9
                    if (cursor <= limitBackward) {
                        break@lab18
                    }
                    cursor--
                }
                break@lab2
            } while (false)
            cursor = limit - v_3
            lab21@ do {
                if (!(eqSB("u"))) {
                    break@lab21
                }
                golab22@ while (true) {
                    var v_10 = limit - cursor
                    lab23@ do {
                        if (!(inGroupingB(G_VOWEL5, 111, 117))) {
                            break@lab23
                        }
                        cursor = limit - v_10
                        break@golab22
                    } while (false)
                    cursor = limit - v_10
                    if (cursor <= limitBackward) {
                        break@lab21
                    }
                    cursor--
                }
                break@lab2
            } while (false)
            cursor = limit - v_3
            if (!(eqSB("\u00FC"))) {
                return false
            }
            golab24@ while (true) {
                var v_11 = limit - cursor
                lab25@ do {
                    if (!(inGroupingB(G_VOWEL6, 246, 252))) {
                        break@lab25
                    }
                    cursor = limit - v_11
                    break@golab24
                } while (false)
                cursor = limit - v_11
                if (cursor <= limitBackward) {
                    return false
                }
                cursor--
            }
        } while (false)
        cursor = limit - v_1
        return true
    }

    private fun markSuffixWithOptionalNConsonant(): Boolean {
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                if (!(eqSB("n"))) {
                    break@lab1
                }
                var v_2 = limit - cursor
                if (!(inGroupingB(G_VOWEL, 97, 305))) {
                    break@lab1
                }
                cursor = limit - v_2
                break@lab0
            } while (false)
            cursor = limit - v_1
            if (true) {
                var v_3 = limit - cursor
                lab2@ do {
                    var v_4 = limit - cursor
                    if (!(eqSB("n"))) {
                        break@lab2
                    }
                    cursor = limit - v_4
                    return false
                } while (false)
                cursor = limit - v_3
            }
            var v_5 = limit - cursor
            if (cursor <= limitBackward) {
                return false
            }
            cursor--
            if (!(inGroupingB(G_VOWEL, 97, 305))) {
                return false
            }
            cursor = limit - v_5
        } while (false)
        return true
    }

    private fun markSuffixWithOptionalSConsonant(): Boolean {
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                if (!(eqSB("s"))) {
                    break@lab1
                }
                var v_2 = limit - cursor
                if (!(inGroupingB(G_VOWEL, 97, 305))) {
                    break@lab1
                }
                cursor = limit - v_2
                break@lab0
            } while (false)
            cursor = limit - v_1
            if (true) {
                var v_3 = limit - cursor
                lab2@ do {
                    var v_4 = limit - cursor
                    if (!(eqSB("s"))) {
                        break@lab2
                    }
                    cursor = limit - v_4
                    return false
                } while (false)
                cursor = limit - v_3
            }
            var v_5 = limit - cursor
            if (cursor <= limitBackward) {
                return false
            }
            cursor--
            if (!(inGroupingB(G_VOWEL, 97, 305))) {
                return false
            }
            cursor = limit - v_5
        } while (false)
        return true
    }

    private fun markSuffixWithOptionalYConsonant(): Boolean {
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                if (!(eqSB("y"))) {
                    break@lab1
                }
                var v_2 = limit - cursor
                if (!(inGroupingB(G_VOWEL, 97, 305))) {
                    break@lab1
                }
                cursor = limit - v_2
                break@lab0
            } while (false)
            cursor = limit - v_1
            if (true) {
                var v_3 = limit - cursor
                lab2@ do {
                    var v_4 = limit - cursor
                    if (!(eqSB("y"))) {
                        break@lab2
                    }
                    cursor = limit - v_4
                    return false
                } while (false)
                cursor = limit - v_3
            }
            var v_5 = limit - cursor
            if (cursor <= limitBackward) {
                return false
            }
            cursor--
            if (!(inGroupingB(G_VOWEL, 97, 305))) {
                return false
            }
            cursor = limit - v_5
        } while (false)
        return true
    }

    private fun markSuffixWithOptionalUVowel(): Boolean {
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                if (!(inGroupingB(G_U, 105, 305))) {
                    break@lab1
                }
                var v_2 = limit - cursor
                if (!(outGroupingB(G_VOWEL, 97, 305))) {
                    break@lab1
                }
                cursor = limit - v_2
                break@lab0
            } while (false)
            cursor = limit - v_1
            if (true) {
                var v_3 = limit - cursor
                lab2@ do {
                    var v_4 = limit - cursor
                    if (!(inGroupingB(G_U, 105, 305))) {
                        break@lab2
                    }
                    cursor = limit - v_4
                    return false
                } while (false)
                cursor = limit - v_3
            }
            var v_5 = limit - cursor
            if (cursor <= limitBackward) {
                return false
            }
            cursor--
            if (!(outGroupingB(G_VOWEL, 97, 305))) {
                return false
            }
            cursor = limit - v_5
        } while (false)
        return true
    }

    private fun markPossessives(): Boolean {
        if (findAmongB(A_0) == 0) {
            return false
        }
        if (!markSuffixWithOptionalUVowel()) {
            return false
        }
        return true
    }

    private fun markSU(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (!(inGroupingB(G_U, 105, 305))) {
            return false
        }
        if (!markSuffixWithOptionalSConsonant()) {
            return false
        }
        return true
    }

    private fun markLArI(): Boolean {
        if (findAmongB(A_1) == 0) {
            return false
        }
        return true
    }

    private fun markYU(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (!(inGroupingB(G_U, 105, 305))) {
            return false
        }
        if (!markSuffixWithOptionalYConsonant()) {
            return false
        }
        return true
    }

    private fun markNU(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_2) == 0) {
            return false
        }
        return true
    }

    private fun markNUn(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_3) == 0) {
            return false
        }
        if (!markSuffixWithOptionalNConsonant()) {
            return false
        }
        return true
    }

    private fun markYA(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_4) == 0) {
            return false
        }
        if (!markSuffixWithOptionalYConsonant()) {
            return false
        }
        return true
    }

    private fun markNA(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_5) == 0) {
            return false
        }
        return true
    }

    private fun markDA(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_6) == 0) {
            return false
        }
        return true
    }

    private fun markNdA(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_7) == 0) {
            return false
        }
        return true
    }

    private fun markDAn(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_8) == 0) {
            return false
        }
        return true
    }

    private fun markNdAn(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_9) == 0) {
            return false
        }
        return true
    }

    private fun markYlA(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_10) == 0) {
            return false
        }
        if (!markSuffixWithOptionalYConsonant()) {
            return false
        }
        return true
    }

    private fun markKi(): Boolean {
        if (!(eqSB("ki"))) {
            return false
        }
        return true
    }

    private fun markNcA(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_11) == 0) {
            return false
        }
        if (!markSuffixWithOptionalNConsonant()) {
            return false
        }
        return true
    }

    private fun markYUm(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_12) == 0) {
            return false
        }
        if (!markSuffixWithOptionalYConsonant()) {
            return false
        }
        return true
    }

    private fun markSUn(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_13) == 0) {
            return false
        }
        return true
    }

    private fun markYUz(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_14) == 0) {
            return false
        }
        if (!markSuffixWithOptionalYConsonant()) {
            return false
        }
        return true
    }

    private fun markSUnUz(): Boolean {
        if (findAmongB(A_15) == 0) {
            return false
        }
        return true
    }

    private fun markLAr(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_16) == 0) {
            return false
        }
        return true
    }

    private fun markNUz(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_17) == 0) {
            return false
        }
        return true
    }

    private fun markDUr(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_18) == 0) {
            return false
        }
        return true
    }

    private fun markCAsInA(): Boolean {
        if (findAmongB(A_19) == 0) {
            return false
        }
        return true
    }

    private fun markYDU(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_20) == 0) {
            return false
        }
        if (!markSuffixWithOptionalYConsonant()) {
            return false
        }
        return true
    }

    private fun markYsA(): Boolean {
        if (findAmongB(A_21) == 0) {
            return false
        }
        if (!markSuffixWithOptionalYConsonant()) {
            return false
        }
        return true
    }

    private fun markYmUs(): Boolean {
        if (!checkVowelHarmony()) {
            return false
        }
        if (findAmongB(A_22) == 0) {
            return false
        }
        if (!markSuffixWithOptionalYConsonant()) {
            return false
        }
        return true
    }

    private fun markYken(): Boolean {
        if (!(eqSB("ken"))) {
            return false
        }
        if (!markSuffixWithOptionalYConsonant()) {
            return false
        }
        return true
    }

    private fun stemNominalVerbSuffixes(): Boolean {
        ket = cursor
        bContinueStemmingNounSuffixes = true
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                lab2@ do {
                    var v_2 = limit - cursor
                    lab3@ do {
                        if (!markYmUs()) {
                            break@lab3
                        }
                        break@lab2
                    } while (false)
                    cursor = limit - v_2
                    lab4@ do {
                        if (!markYDU()) {
                            break@lab4
                        }
                        break@lab2
                    } while (false)
                    cursor = limit - v_2
                    lab5@ do {
                        if (!markYsA()) {
                            break@lab5
                        }
                        break@lab2
                    } while (false)
                    cursor = limit - v_2
                    if (!markYken()) {
                        break@lab1
                    }
                } while (false)
                break@lab0
            } while (false)
            cursor = limit - v_1
            lab6@ do {
                if (!markCAsInA()) {
                    break@lab6
                }
                lab7@ do {
                    var v_3 = limit - cursor
                    lab8@ do {
                        if (!markSUnUz()) {
                            break@lab8
                        }
                        break@lab7
                    } while (false)
                    cursor = limit - v_3
                    lab9@ do {
                        if (!markLAr()) {
                            break@lab9
                        }
                        break@lab7
                    } while (false)
                    cursor = limit - v_3
                    lab10@ do {
                        if (!markYUm()) {
                            break@lab10
                        }
                        break@lab7
                    } while (false)
                    cursor = limit - v_3
                    lab11@ do {
                        if (!markSUn()) {
                            break@lab11
                        }
                        break@lab7
                    } while (false)
                    cursor = limit - v_3
                    lab12@ do {
                        if (!markYUz()) {
                            break@lab12
                        }
                        break@lab7
                    } while (false)
                    cursor = limit - v_3
                } while (false)
                if (!markYmUs()) {
                    break@lab6
                }
                break@lab0
            } while (false)
            cursor = limit - v_1
            lab13@ do {
                if (!markLAr()) {
                    break@lab13
                }
                bra = cursor
                sliceDel()
                var v_4 = limit - cursor
                lab14@ do {
                    ket = cursor
                    lab15@ do {
                        var v_5 = limit - cursor
                        lab16@ do {
                            if (!markDUr()) {
                                break@lab16
                            }
                            break@lab15
                        } while (false)
                        cursor = limit - v_5
                        lab17@ do {
                            if (!markYDU()) {
                                break@lab17
                            }
                            break@lab15
                        } while (false)
                        cursor = limit - v_5
                        lab18@ do {
                            if (!markYsA()) {
                                break@lab18
                            }
                            break@lab15
                        } while (false)
                        cursor = limit - v_5
                        if (!markYmUs()) {
                            cursor = limit - v_4
                            break@lab14
                        }
                    } while (false)
                } while (false)
                bContinueStemmingNounSuffixes = false
                break@lab0
            } while (false)
            cursor = limit - v_1
            lab19@ do {
                if (!markNUz()) {
                    break@lab19
                }
                lab20@ do {
                    var v_6 = limit - cursor
                    lab21@ do {
                        if (!markYDU()) {
                            break@lab21
                        }
                        break@lab20
                    } while (false)
                    cursor = limit - v_6
                    if (!markYsA()) {
                        break@lab19
                    }
                } while (false)
                break@lab0
            } while (false)
            cursor = limit - v_1
            lab22@ do {
                lab23@ do {
                    var v_7 = limit - cursor
                    lab24@ do {
                        if (!markSUnUz()) {
                            break@lab24
                        }
                        break@lab23
                    } while (false)
                    cursor = limit - v_7
                    lab25@ do {
                        if (!markYUz()) {
                            break@lab25
                        }
                        break@lab23
                    } while (false)
                    cursor = limit - v_7
                    lab26@ do {
                        if (!markSUn()) {
                            break@lab26
                        }
                        break@lab23
                    } while (false)
                    cursor = limit - v_7
                    if (!markYUm()) {
                        break@lab22
                    }
                } while (false)
                bra = cursor
                sliceDel()
                var v_8 = limit - cursor
                lab27@ do {
                    ket = cursor
                    if (!markYmUs()) {
                        cursor = limit - v_8
                        break@lab27
                    }
                } while (false)
                break@lab0
            } while (false)
            cursor = limit - v_1
            if (!markDUr()) {
                return false
            }
            bra = cursor
            sliceDel()
            var v_9 = limit - cursor
            lab28@ do {
                ket = cursor
                lab29@ do {
                    var v_10 = limit - cursor
                    lab30@ do {
                        if (!markSUnUz()) {
                            break@lab30
                        }
                        break@lab29
                    } while (false)
                    cursor = limit - v_10
                    lab31@ do {
                        if (!markLAr()) {
                            break@lab31
                        }
                        break@lab29
                    } while (false)
                    cursor = limit - v_10
                    lab32@ do {
                        if (!markYUm()) {
                            break@lab32
                        }
                        break@lab29
                    } while (false)
                    cursor = limit - v_10
                    lab33@ do {
                        if (!markSUn()) {
                            break@lab33
                        }
                        break@lab29
                    } while (false)
                    cursor = limit - v_10
                    lab34@ do {
                        if (!markYUz()) {
                            break@lab34
                        }
                        break@lab29
                    } while (false)
                    cursor = limit - v_10
                } while (false)
                if (!markYmUs()) {
                    cursor = limit - v_9
                    break@lab28
                }
            } while (false)
        } while (false)
        bra = cursor
        sliceDel()
        return true
    }

    private fun stemSuffixChainBeforeKi(): Boolean {
        ket = cursor
        if (!markKi()) {
            return false
        }
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                if (!markDA()) {
                    break@lab1
                }
                bra = cursor
                sliceDel()
                var v_2 = limit - cursor
                lab2@ do {
                    ket = cursor
                    lab3@ do {
                        var v_3 = limit - cursor
                        lab4@ do {
                            if (!markLAr()) {
                                break@lab4
                            }
                            bra = cursor
                            sliceDel()
                            var v_4 = limit - cursor
                            lab5@ do {
                                if (!stemSuffixChainBeforeKi()) {
                                    cursor = limit - v_4
                                    break@lab5
                                }
                            } while (false)
                            break@lab3
                        } while (false)
                        cursor = limit - v_3
                        if (!markPossessives()) {
                            cursor = limit - v_2
                            break@lab2
                        }
                        bra = cursor
                        sliceDel()
                        var v_5 = limit - cursor
                        lab6@ do {
                            ket = cursor
                            if (!markLAr()) {
                                cursor = limit - v_5
                                break@lab6
                            }
                            bra = cursor
                            sliceDel()
                            if (!stemSuffixChainBeforeKi()) {
                                cursor = limit - v_5
                                break@lab6
                            }
                        } while (false)
                    } while (false)
                } while (false)
                break@lab0
            } while (false)
            cursor = limit - v_1
            lab7@ do {
                if (!markNUn()) {
                    break@lab7
                }
                bra = cursor
                sliceDel()
                var v_6 = limit - cursor
                lab8@ do {
                    ket = cursor
                    lab9@ do {
                        var v_7 = limit - cursor
                        lab10@ do {
                            if (!markLArI()) {
                                break@lab10
                            }
                            bra = cursor
                            sliceDel()
                            break@lab9
                        } while (false)
                        cursor = limit - v_7
                        lab11@ do {
                            ket = cursor
                            lab12@ do {
                                var v_8 = limit - cursor
                                lab13@ do {
                                    if (!markPossessives()) {
                                        break@lab13
                                    }
                                    break@lab12
                                } while (false)
                                cursor = limit - v_8
                                if (!markSU()) {
                                    break@lab11
                                }
                            } while (false)
                            bra = cursor
                            sliceDel()
                            var v_9 = limit - cursor
                            lab14@ do {
                                ket = cursor
                                if (!markLAr()) {
                                    cursor = limit - v_9
                                    break@lab14
                                }
                                bra = cursor
                                sliceDel()
                                if (!stemSuffixChainBeforeKi()) {
                                    cursor = limit - v_9
                                    break@lab14
                                }
                            } while (false)
                            break@lab9
                        } while (false)
                        cursor = limit - v_7
                        if (!stemSuffixChainBeforeKi()) {
                            cursor = limit - v_6
                            break@lab8
                        }
                    } while (false)
                } while (false)
                break@lab0
            } while (false)
            cursor = limit - v_1
            if (!markNdA()) {
                return false
            }
            lab15@ do {
                var v_10 = limit - cursor
                lab16@ do {
                    if (!markLArI()) {
                        break@lab16
                    }
                    bra = cursor
                    sliceDel()
                    break@lab15
                } while (false)
                cursor = limit - v_10
                lab17@ do {
                    if (!markSU()) {
                        break@lab17
                    }
                    bra = cursor
                    sliceDel()
                    var v_11 = limit - cursor
                    lab18@ do {
                        ket = cursor
                        if (!markLAr()) {
                            cursor = limit - v_11
                            break@lab18
                        }
                        bra = cursor
                        sliceDel()
                        if (!stemSuffixChainBeforeKi()) {
                            cursor = limit - v_11
                            break@lab18
                        }
                    } while (false)
                    break@lab15
                } while (false)
                cursor = limit - v_10
                if (!stemSuffixChainBeforeKi()) {
                    return false
                }
            } while (false)
        } while (false)
        return true
    }

    private fun stemNounSuffixes(): Boolean {
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                ket = cursor
                if (!markLAr()) {
                    break@lab1
                }
                bra = cursor
                sliceDel()
                var v_2 = limit - cursor
                lab2@ do {
                    if (!stemSuffixChainBeforeKi()) {
                        cursor = limit - v_2
                        break@lab2
                    }
                } while (false)
                break@lab0
            } while (false)
            cursor = limit - v_1
            lab3@ do {
                ket = cursor
                if (!markNcA()) {
                    break@lab3
                }
                bra = cursor
                sliceDel()
                var v_3 = limit - cursor
                lab4@ do {
                    lab5@ do {
                        var v_4 = limit - cursor
                        lab6@ do {
                            ket = cursor
                            if (!markLArI()) {
                                break@lab6
                            }
                            bra = cursor
                            sliceDel()
                            break@lab5
                        } while (false)
                        cursor = limit - v_4
                        lab7@ do {
                            ket = cursor
                            lab8@ do {
                                var v_5 = limit - cursor
                                lab9@ do {
                                    if (!markPossessives()) {
                                        break@lab9
                                    }
                                    break@lab8
                                } while (false)
                                cursor = limit - v_5
                                if (!markSU()) {
                                    break@lab7
                                }
                            } while (false)
                            bra = cursor
                            sliceDel()
                            var v_6 = limit - cursor
                            lab10@ do {
                                ket = cursor
                                if (!markLAr()) {
                                    cursor = limit - v_6
                                    break@lab10
                                }
                                bra = cursor
                                sliceDel()
                                if (!stemSuffixChainBeforeKi()) {
                                    cursor = limit - v_6
                                    break@lab10
                                }
                            } while (false)
                            break@lab5
                        } while (false)
                        cursor = limit - v_4
                        ket = cursor
                        if (!markLAr()) {
                            cursor = limit - v_3
                            break@lab4
                        }
                        bra = cursor
                        sliceDel()
                        if (!stemSuffixChainBeforeKi()) {
                            cursor = limit - v_3
                            break@lab4
                        }
                    } while (false)
                } while (false)
                break@lab0
            } while (false)
            cursor = limit - v_1
            lab11@ do {
                ket = cursor
                lab12@ do {
                    var v_7 = limit - cursor
                    lab13@ do {
                        if (!markNdA()) {
                            break@lab13
                        }
                        break@lab12
                    } while (false)
                    cursor = limit - v_7
                    if (!markNA()) {
                        break@lab11
                    }
                } while (false)
                lab14@ do {
                    var v_8 = limit - cursor
                    lab15@ do {
                        if (!markLArI()) {
                            break@lab15
                        }
                        bra = cursor
                        sliceDel()
                        break@lab14
                    } while (false)
                    cursor = limit - v_8
                    lab16@ do {
                        if (!markSU()) {
                            break@lab16
                        }
                        bra = cursor
                        sliceDel()
                        var v_9 = limit - cursor
                        lab17@ do {
                            ket = cursor
                            if (!markLAr()) {
                                cursor = limit - v_9
                                break@lab17
                            }
                            bra = cursor
                            sliceDel()
                            if (!stemSuffixChainBeforeKi()) {
                                cursor = limit - v_9
                                break@lab17
                            }
                        } while (false)
                        break@lab14
                    } while (false)
                    cursor = limit - v_8
                    if (!stemSuffixChainBeforeKi()) {
                        break@lab11
                    }
                } while (false)
                break@lab0
            } while (false)
            cursor = limit - v_1
            lab18@ do {
                ket = cursor
                lab19@ do {
                    var v_10 = limit - cursor
                    lab20@ do {
                        if (!markNdAn()) {
                            break@lab20
                        }
                        break@lab19
                    } while (false)
                    cursor = limit - v_10
                    if (!markNU()) {
                        break@lab18
                    }
                } while (false)
                lab21@ do {
                    var v_11 = limit - cursor
                    lab22@ do {
                        if (!markSU()) {
                            break@lab22
                        }
                        bra = cursor
                        sliceDel()
                        var v_12 = limit - cursor
                        lab23@ do {
                            ket = cursor
                            if (!markLAr()) {
                                cursor = limit - v_12
                                break@lab23
                            }
                            bra = cursor
                            sliceDel()
                            if (!stemSuffixChainBeforeKi()) {
                                cursor = limit - v_12
                                break@lab23
                            }
                        } while (false)
                        break@lab21
                    } while (false)
                    cursor = limit - v_11
                    if (!markLArI()) {
                        break@lab18
                    }
                } while (false)
                break@lab0
            } while (false)
            cursor = limit - v_1
            lab24@ do {
                ket = cursor
                if (!markDAn()) {
                    break@lab24
                }
                bra = cursor
                sliceDel()
                var v_13 = limit - cursor
                lab25@ do {
                    ket = cursor
                    lab26@ do {
                        var v_14 = limit - cursor
                        lab27@ do {
                            if (!markPossessives()) {
                                break@lab27
                            }
                            bra = cursor
                            sliceDel()
                            var v_15 = limit - cursor
                            lab28@ do {
                                ket = cursor
                                if (!markLAr()) {
                                    cursor = limit - v_15
                                    break@lab28
                                }
                                bra = cursor
                                sliceDel()
                                if (!stemSuffixChainBeforeKi()) {
                                    cursor = limit - v_15
                                    break@lab28
                                }
                            } while (false)
                            break@lab26
                        } while (false)
                        cursor = limit - v_14
                        lab29@ do {
                            if (!markLAr()) {
                                break@lab29
                            }
                            bra = cursor
                            sliceDel()
                            var v_16 = limit - cursor
                            lab30@ do {
                                if (!stemSuffixChainBeforeKi()) {
                                    cursor = limit - v_16
                                    break@lab30
                                }
                            } while (false)
                            break@lab26
                        } while (false)
                        cursor = limit - v_14
                        if (!stemSuffixChainBeforeKi()) {
                            cursor = limit - v_13
                            break@lab25
                        }
                    } while (false)
                } while (false)
                break@lab0
            } while (false)
            cursor = limit - v_1
            lab31@ do {
                ket = cursor
                lab32@ do {
                    var v_17 = limit - cursor
                    lab33@ do {
                        if (!markNUn()) {
                            break@lab33
                        }
                        break@lab32
                    } while (false)
                    cursor = limit - v_17
                    if (!markYlA()) {
                        break@lab31
                    }
                } while (false)
                bra = cursor
                sliceDel()
                var v_18 = limit - cursor
                lab34@ do {
                    lab35@ do {
                        var v_19 = limit - cursor
                        lab36@ do {
                            ket = cursor
                            if (!markLAr()) {
                                break@lab36
                            }
                            bra = cursor
                            sliceDel()
                            if (!stemSuffixChainBeforeKi()) {
                                break@lab36
                            }
                            break@lab35
                        } while (false)
                        cursor = limit - v_19
                        lab37@ do {
                            ket = cursor
                            lab38@ do {
                                var v_20 = limit - cursor
                                lab39@ do {
                                    if (!markPossessives()) {
                                        break@lab39
                                    }
                                    break@lab38
                                } while (false)
                                cursor = limit - v_20
                                if (!markSU()) {
                                    break@lab37
                                }
                            } while (false)
                            bra = cursor
                            sliceDel()
                            var v_21 = limit - cursor
                            lab40@ do {
                                ket = cursor
                                if (!markLAr()) {
                                    cursor = limit - v_21
                                    break@lab40
                                }
                                bra = cursor
                                sliceDel()
                                if (!stemSuffixChainBeforeKi()) {
                                    cursor = limit - v_21
                                    break@lab40
                                }
                            } while (false)
                            break@lab35
                        } while (false)
                        cursor = limit - v_19
                        if (!stemSuffixChainBeforeKi()) {
                            cursor = limit - v_18
                            break@lab34
                        }
                    } while (false)
                } while (false)
                break@lab0
            } while (false)
            cursor = limit - v_1
            lab41@ do {
                ket = cursor
                if (!markLArI()) {
                    break@lab41
                }
                bra = cursor
                sliceDel()
                break@lab0
            } while (false)
            cursor = limit - v_1
            lab42@ do {
                if (!stemSuffixChainBeforeKi()) {
                    break@lab42
                }
                break@lab0
            } while (false)
            cursor = limit - v_1
            lab43@ do {
                ket = cursor
                lab44@ do {
                    var v_22 = limit - cursor
                    lab45@ do {
                        if (!markDA()) {
                            break@lab45
                        }
                        break@lab44
                    } while (false)
                    cursor = limit - v_22
                    lab46@ do {
                        if (!markYU()) {
                            break@lab46
                        }
                        break@lab44
                    } while (false)
                    cursor = limit - v_22
                    if (!markYA()) {
                        break@lab43
                    }
                } while (false)
                bra = cursor
                sliceDel()
                var v_23 = limit - cursor
                lab47@ do {
                    ket = cursor
                    lab48@ do {
                        var v_24 = limit - cursor
                        lab49@ do {
                            if (!markPossessives()) {
                                break@lab49
                            }
                            bra = cursor
                            sliceDel()
                            var v_25 = limit - cursor
                            lab50@ do {
                                ket = cursor
                                if (!markLAr()) {
                                    cursor = limit - v_25
                                    break@lab50
                                }
                            } while (false)
                            break@lab48
                        } while (false)
                        cursor = limit - v_24
                        if (!markLAr()) {
                            cursor = limit - v_23
                            break@lab47
                        }
                    } while (false)
                    bra = cursor
                    sliceDel()
                    ket = cursor
                    if (!stemSuffixChainBeforeKi()) {
                        cursor = limit - v_23
                        break@lab47
                    }
                } while (false)
                break@lab0
            } while (false)
            cursor = limit - v_1
            ket = cursor
            lab51@ do {
                var v_26 = limit - cursor
                lab52@ do {
                    if (!markPossessives()) {
                        break@lab52
                    }
                    break@lab51
                } while (false)
                cursor = limit - v_26
                if (!markSU()) {
                    return false
                }
            } while (false)
            bra = cursor
            sliceDel()
            var v_27 = limit - cursor
            lab53@ do {
                ket = cursor
                if (!markLAr()) {
                    cursor = limit - v_27
                    break@lab53
                }
                bra = cursor
                sliceDel()
                if (!stemSuffixChainBeforeKi()) {
                    cursor = limit - v_27
                    break@lab53
                }
            } while (false)
        } while (false)
        return true
    }

    private fun postProcessLastConsonants(): Boolean {
        var among_var = 0
        ket = cursor
        among_var = findAmongB(A_23)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> sliceFrom("p")
            2 -> sliceFrom("\u00E7")
            3 -> sliceFrom("t")
            4 -> sliceFrom("k")
        }
        return true
    }

    private fun appendUToStemsEndingWithDOrG(): Boolean {
        ket = cursor
        bra = cursor
        lab0@ do {
            var v_1 = limit - cursor
            lab1@ do {
                if (!(eqSB("d"))) {
                    break@lab1
                }
                break@lab0
            } while (false)
            cursor = limit - v_1
            if (!(eqSB("g"))) {
                return false
            }
        } while (false)
        golab2@ while (true) {
            var v_2 = limit - cursor
            lab3@ do {
                if (!(inGroupingB(G_VOWEL, 97, 305))) {
                    break@lab3
                }
                cursor = limit - v_2
                break@golab2
            } while (false)
            cursor = limit - v_2
            if (cursor <= limitBackward) {
                return false
            }
            cursor--
        }
        lab4@ do {
            var v_3 = limit - cursor
            lab5@ do {
                lab6@ do {
                    var v_4 = limit - cursor
                    lab7@ do {
                        if (!(eqSB("a"))) {
                            break@lab7
                        }
                        break@lab6
                    } while (false)
                    cursor = limit - v_4
                    if (!(eqSB("\u0131"))) {
                        break@lab5
                    }
                } while (false)
                sliceFrom("\u0131")
                break@lab4
            } while (false)
            cursor = limit - v_3
            lab8@ do {
                lab9@ do {
                    var v_5 = limit - cursor
                    lab10@ do {
                        if (!(eqSB("e"))) {
                            break@lab10
                        }
                        break@lab9
                    } while (false)
                    cursor = limit - v_5
                    if (!(eqSB("i"))) {
                        break@lab8
                    }
                } while (false)
                sliceFrom("i")
                break@lab4
            } while (false)
            cursor = limit - v_3
            lab11@ do {
                lab12@ do {
                    var v_6 = limit - cursor
                    lab13@ do {
                        if (!(eqSB("o"))) {
                            break@lab13
                        }
                        break@lab12
                    } while (false)
                    cursor = limit - v_6
                    if (!(eqSB("u"))) {
                        break@lab11
                    }
                } while (false)
                sliceFrom("u")
                break@lab4
            } while (false)
            cursor = limit - v_3
            lab14@ do {
                var v_7 = limit - cursor
                lab15@ do {
                    if (!(eqSB("\u00F6"))) {
                        break@lab15
                    }
                    break@lab14
                } while (false)
                cursor = limit - v_7
                if (!(eqSB("\u00FC"))) {
                    return false
                }
            } while (false)
            sliceFrom("\u00FC")
        } while (false)
        return true
    }

    private fun isReservedWord(): Boolean {
        if (!(eqSB("ad"))) {
            return false
        }
        var v_1 = limit - cursor
        lab0@ do {
            if (!(eqSB("soy"))) {
                cursor = limit - v_1
                break@lab0
            }
        } while (false)
        if (cursor > limitBackward) {
            return false
        }
        return true
    }

    private fun moreThanOneSyllableWord(): Boolean {
        var v_1 = cursor
        loop0@ for (v_2 in 2 downTo 1) {
            golab0@ while (true) {
                lab1@ do {
                    if (!(inGrouping(G_VOWEL, 97, 305))) {
                        break@lab1
                    }
                    break@golab0
                } while (false)
                if (cursor >= limit) {
                    return false
                }
                cursor++
            }
        }
        cursor = v_1
        return true
    }

    private fun postlude(): Boolean {
        limitBackward = cursor
        cursor = limit
        if (true) {
            var v_1 = limit - cursor
            lab0@ do {
                if (!isReservedWord()) {
                    break@lab0
                }
                return false
            } while (false)
            cursor = limit - v_1
        }
        var v_2 = limit - cursor
        appendUToStemsEndingWithDOrG()
        cursor = limit - v_2
        var v_3 = limit - cursor
        postProcessLastConsonants()
        cursor = limit - v_3
        cursor = limitBackward
        return true
    }

    override fun stem(): Boolean {
        if (!moreThanOneSyllableWord()) {
            return false
        }
        limitBackward = cursor
        cursor = limit
        var v_1 = limit - cursor
        stemNominalVerbSuffixes()
        cursor = limit - v_1
        if (!(bContinueStemmingNounSuffixes)) {
            return false
        }
        var v_2 = limit - cursor
        stemNounSuffixes()
        cursor = limit - v_2
        cursor = limitBackward
        if (!postlude()) {
            return false
        }
        return true
    }

    private companion object {
        val A_0 = arrayOf(
            Among("m", -1, -1),
            Among("n", -1, -1),
            Among("miz", -1, -1),
            Among("niz", -1, -1),
            Among("muz", -1, -1),
            Among("nuz", -1, -1),
            Among("m\u00FCz", -1, -1),
            Among("n\u00FCz", -1, -1),
            Among("m\u0131z", -1, -1),
            Among("n\u0131z", -1, -1),
        )

        val A_1 = arrayOf(
            Among("leri", -1, -1),
            Among("lar\u0131", -1, -1),
        )

        val A_2 = arrayOf(
            Among("ni", -1, -1),
            Among("nu", -1, -1),
            Among("n\u00FC", -1, -1),
            Among("n\u0131", -1, -1),
        )

        val A_3 = arrayOf(
            Among("in", -1, -1),
            Among("un", -1, -1),
            Among("\u00FCn", -1, -1),
            Among("\u0131n", -1, -1),
        )

        val A_4 = arrayOf(
            Among("a", -1, -1),
            Among("e", -1, -1),
        )

        val A_5 = arrayOf(
            Among("na", -1, -1),
            Among("ne", -1, -1),
        )

        val A_6 = arrayOf(
            Among("da", -1, -1),
            Among("ta", -1, -1),
            Among("de", -1, -1),
            Among("te", -1, -1),
        )

        val A_7 = arrayOf(
            Among("nda", -1, -1),
            Among("nde", -1, -1),
        )

        val A_8 = arrayOf(
            Among("dan", -1, -1),
            Among("tan", -1, -1),
            Among("den", -1, -1),
            Among("ten", -1, -1),
        )

        val A_9 = arrayOf(
            Among("ndan", -1, -1),
            Among("nden", -1, -1),
        )

        val A_10 = arrayOf(
            Among("la", -1, -1),
            Among("le", -1, -1),
        )

        val A_11 = arrayOf(
            Among("ca", -1, -1),
            Among("ce", -1, -1),
        )

        val A_12 = arrayOf(
            Among("im", -1, -1),
            Among("um", -1, -1),
            Among("\u00FCm", -1, -1),
            Among("\u0131m", -1, -1),
        )

        val A_13 = arrayOf(
            Among("sin", -1, -1),
            Among("sun", -1, -1),
            Among("s\u00FCn", -1, -1),
            Among("s\u0131n", -1, -1),
        )

        val A_14 = arrayOf(
            Among("iz", -1, -1),
            Among("uz", -1, -1),
            Among("\u00FCz", -1, -1),
            Among("\u0131z", -1, -1),
        )

        val A_15 = arrayOf(
            Among("siniz", -1, -1),
            Among("sunuz", -1, -1),
            Among("s\u00FCn\u00FCz", -1, -1),
            Among("s\u0131n\u0131z", -1, -1),
        )

        val A_16 = arrayOf(
            Among("lar", -1, -1),
            Among("ler", -1, -1),
        )

        val A_17 = arrayOf(
            Among("niz", -1, -1),
            Among("nuz", -1, -1),
            Among("n\u00FCz", -1, -1),
            Among("n\u0131z", -1, -1),
        )

        val A_18 = arrayOf(
            Among("dir", -1, -1),
            Among("tir", -1, -1),
            Among("dur", -1, -1),
            Among("tur", -1, -1),
            Among("d\u00FCr", -1, -1),
            Among("t\u00FCr", -1, -1),
            Among("d\u0131r", -1, -1),
            Among("t\u0131r", -1, -1),
        )

        val A_19 = arrayOf(
            Among("cas\u0131na", -1, -1),
            Among("cesine", -1, -1),
        )

        val A_20 = arrayOf(
            Among("di", -1, -1),
            Among("ti", -1, -1),
            Among("dik", -1, -1),
            Among("tik", -1, -1),
            Among("duk", -1, -1),
            Among("tuk", -1, -1),
            Among("d\u00FCk", -1, -1),
            Among("t\u00FCk", -1, -1),
            Among("d\u0131k", -1, -1),
            Among("t\u0131k", -1, -1),
            Among("dim", -1, -1),
            Among("tim", -1, -1),
            Among("dum", -1, -1),
            Among("tum", -1, -1),
            Among("d\u00FCm", -1, -1),
            Among("t\u00FCm", -1, -1),
            Among("d\u0131m", -1, -1),
            Among("t\u0131m", -1, -1),
            Among("din", -1, -1),
            Among("tin", -1, -1),
            Among("dun", -1, -1),
            Among("tun", -1, -1),
            Among("d\u00FCn", -1, -1),
            Among("t\u00FCn", -1, -1),
            Among("d\u0131n", -1, -1),
            Among("t\u0131n", -1, -1),
            Among("du", -1, -1),
            Among("tu", -1, -1),
            Among("d\u00FC", -1, -1),
            Among("t\u00FC", -1, -1),
            Among("d\u0131", -1, -1),
            Among("t\u0131", -1, -1),
        )

        val A_21 = arrayOf(
            Among("sa", -1, -1),
            Among("se", -1, -1),
            Among("sak", -1, -1),
            Among("sek", -1, -1),
            Among("sam", -1, -1),
            Among("sem", -1, -1),
            Among("san", -1, -1),
            Among("sen", -1, -1),
        )

        val A_22 = arrayOf(
            Among("mi\u015F", -1, -1),
            Among("mu\u015F", -1, -1),
            Among("m\u00FC\u015F", -1, -1),
            Among("m\u0131\u015F", -1, -1),
        )

        val A_23 = arrayOf(
            Among("b", -1, 1),
            Among("c", -1, 2),
            Among("d", -1, 3),
            Among("\u011F", -1, 4),
        )

        val G_VOWEL = charArrayOf(17.toChar(), 65.toChar(), 16.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 32.toChar(), 8.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 1.toChar())

        val G_U = charArrayOf(1.toChar(), 16.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 8.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 1.toChar())

        val G_VOWEL1 = charArrayOf(1.toChar(), 64.toChar(), 16.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 1.toChar())

        val G_VOWEL2 = charArrayOf(17.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 130.toChar())

        val G_VOWEL3 = charArrayOf(1.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 1.toChar())

        val G_VOWEL4 = charArrayOf(17.toChar())

        val G_VOWEL5 = charArrayOf(65.toChar())

        val G_VOWEL6 = charArrayOf(65.toChar())
    }
}

/**
 * Strips all characters after an apostrophe (`'` or `’`), including the apostrophe itself, matching
 * Apache Lucene's `ApostropheFilter` for Turkish proper-noun suffix separation.
 */
public object ApostropheFilter : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val term = token.term
        val cut = term.indexOfAny(charArrayOf('\'', '\u2019'))
        if (cut >= 0) token.copy(term = term.substring(0, cut)) else token
    }
}

/**
 * Normalizes Turkish token text to lowercase matching Apache Lucene's `TurkishLowerCaseFilter`:
 * handles dotted/dotless `I` (`I` followed by combining dot above becomes `i` with the dot
 * deleted, plain `I` becomes `ı`, `İ` becomes `i`), and lowercases all other code points.
 */
public object TurkishLowerCaseFilter : TokenFilter {
    private const val LATIN_CAPITAL_LETTER_I = 0x0049
    private const val COMBINING_DOT_ABOVE = 0x0307

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val folded = fold(token.term)
        if (folded === token.term) token else token.copy(term = folded)
    }

    internal fun fold(term: String): String {
        var iOrAfter = false
        var changed = false
        val sb = StringBuilder(term.length)
        var i = 0
        while (i < term.length) {
            val cp = codePointAt(term, i)
            val count = charCount(cp)
            val isNsm = cp < 0x10000 && cp.toChar().category == CharCategory.NON_SPACING_MARK
            iOrAfter = cp == LATIN_CAPITAL_LETTER_I || (iOrAfter && isNsm)

            if (iOrAfter) {
                if (cp == COMBINING_DOT_ABOVE) {
                    changed = true
                    i += count
                    continue
                }
                if (cp == LATIN_CAPITAL_LETTER_I) {
                    changed = true
                    if (isBeforeDot(term, i + 1)) {
                        sb.append('i')
                    } else {
                        sb.append('\u0131')
                        iOrAfter = false
                    }
                    i += 1
                    continue
                }
            }

            if (count == 2) {
                val pair = term.substring(i, i + 2)
                val lower = pair.lowercase()
                val kept = if (lower.length == 2) lower else pair
                if (kept != pair) changed = true
                sb.append(kept)
            } else {
                val ch = term[i]
                val lower = ch.lowercaseChar()
                if (lower != ch) changed = true
                sb.append(lower)
            }
            i += count
        }
        return if (changed) sb.toString() else term
    }

    private fun isBeforeDot(s: String, pos: Int): Boolean {
        var i = pos
        while (i < s.length) {
            val cp = codePointAt(s, i)
            if (cp >= 0x10000 || cp.toChar().category != CharCategory.NON_SPACING_MARK) return false
            if (cp == COMBINING_DOT_ABOVE) return true
            i += charCount(cp)
        }
        return false
    }
}

/**
 * Snowball stemmer filter for Turkish matching Apache Lucene's
 * `SnowballFilter(TurkishStemmer)`.
 */
public class TurkishStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private val stemmer = TurkishSnowballStemmer()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemmer.stemWord(token.term))
    }
}

/**
 * Turkish [Analyzer]: [Uax29StandardTokenizer] -> [ApostropheFilter] -> [TurkishLowerCaseFilter] ->
 * [StopFilter] -> [TurkishStemFilter], matching Apache Lucene's `TurkishAnalyzer`.
 */
public class TurkishAnalyzer(
    private val stopWords: Set<String> = TurkishStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        ApostropheFilter,
        TurkishLowerCaseFilter,
        StopFilter(stopWords),
        TurkishStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [TurkishAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = TurkishStopWords
    }
}
