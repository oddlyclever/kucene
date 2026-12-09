package com.oddlyclever.kucene.analysis


internal class EnglishSnowballStemmer : SnowballProgram() {
    private val a_0 = arrayOf(
    Among("arsen", -1, -1), Among("commun", -1, -1), Among("gener", -1, -1)
    )
    private val a_1 = arrayOf(
    Among("'", -1, 1), Among("'s'", 0, 1), Among("'s", -1, 1)
    )
    private val a_2 = arrayOf(
    Among("ied", -1, 2),
    Among("s", -1, 3),
    Among("ies", 1, 2),
    Among("sses", 1, 1),
    Among("ss", 1, -1),
    Among("us", 1, -1)
    )
    private val a_3 = arrayOf(
    Among("", -1, 3),
    Among("bb", 0, 2),
    Among("dd", 0, 2),
    Among("ff", 0, 2),
    Among("gg", 0, 2),
    Among("bl", 0, 1),
    Among("mm", 0, 2),
    Among("nn", 0, 2),
    Among("pp", 0, 2),
    Among("rr", 0, 2),
    Among("at", 0, 1),
    Among("tt", 0, 2),
    Among("iz", 0, 1)
    )
    private val a_4 = arrayOf(
    Among("ed", -1, 2),
    Among("eed", 0, 1),
    Among("ing", -1, 2),
    Among("edly", -1, 2),
    Among("eedly", 3, 1),
    Among("ingly", -1, 2)
    )
    private val a_5 = arrayOf(
    Among("anci", -1, 3),
    Among("enci", -1, 2),
    Among("ogi", -1, 13),
    Among("li", -1, 15),
    Among("bli", 3, 12),
    Among("abli", 4, 4),
    Among("alli", 3, 8),
    Among("fulli", 3, 9),
    Among("lessli", 3, 14),
    Among("ousli", 3, 10),
    Among("entli", 3, 5),
    Among("aliti", -1, 8),
    Among("biliti", -1, 12),
    Among("iviti", -1, 11),
    Among("tional", -1, 1),
    Among("ational", 14, 7),
    Among("alism", -1, 8),
    Among("ation", -1, 7),
    Among("ization", 17, 6),
    Among("izer", -1, 6),
    Among("ator", -1, 7),
    Among("iveness", -1, 11),
    Among("fulness", -1, 9),
    Among("ousness", -1, 10)
    )
    private val a_6 = arrayOf(
    Among("icate", -1, 4),
    Among("ative", -1, 6),
    Among("alize", -1, 3),
    Among("iciti", -1, 4),
    Among("ical", -1, 4),
    Among("tional", -1, 1),
    Among("ational", 5, 2),
    Among("ful", -1, 5),
    Among("ness", -1, 5)
    )
    private val a_7 = arrayOf(
    Among("ic", -1, 1),
    Among("ance", -1, 1),
    Among("ence", -1, 1),
    Among("able", -1, 1),
    Among("ible", -1, 1),
    Among("ate", -1, 1),
    Among("ive", -1, 1),
    Among("ize", -1, 1),
    Among("iti", -1, 1),
    Among("al", -1, 1),
    Among("ism", -1, 1),
    Among("ion", -1, 2),
    Among("er", -1, 1),
    Among("ous", -1, 1),
    Among("ant", -1, 1),
    Among("ent", -1, 1),
    Among("ment", 15, 1),
    Among("ement", 16, 1)
    )
    private val a_8 = arrayOf(
Among("e", -1, 1), Among("l", -1, 2)
    )
    private val a_9 = arrayOf(
    Among("succeed", -1, -1),
    Among("proceed", -1, -1),
    Among("exceed", -1, -1),
    Among("canning", -1, -1),
    Among("inning", -1, -1),
    Among("earring", -1, -1),
    Among("herring", -1, -1),
    Among("outing", -1, -1)
    )
    private val a_10 = arrayOf(
    Among("andes", -1, -1),
    Among("atlas", -1, -1),
    Among("bias", -1, -1),
    Among("cosmos", -1, -1),
    Among("dying", -1, 3),
    Among("early", -1, 9),
    Among("gently", -1, 7),
    Among("howe", -1, -1),
    Among("idly", -1, 6),
    Among("lying", -1, 4),
    Among("news", -1, -1),
    Among("only", -1, 10),
    Among("singly", -1, 11),
    Among("skies", -1, 2),
    Among("skis", -1, 1),
    Among("sky", -1, -1),
    Among("tying", -1, 5),
    Among("ugly", -1, 8)
    )
    private val g_aeo = charArrayOf(Char(17), Char(64))
    private val g_v = charArrayOf(Char(17), Char(65), Char(16), Char(1))
    private val g_v_WXY = charArrayOf(Char(1), Char(17), Char(65), Char(208), Char(1))
    private val g_valid_LI = charArrayOf(Char(55), Char(141), Char(2))
    private var B_Y_found: Boolean = false
    private var I_p2: Int = 0
    private var I_p1: Int = 0
  private fun r_prelude(): Boolean {
    B_Y_found = false
    var v_1 = cursor
    lab0@ for (_b in 0..0) {
      bra = cursor
      if (!(eqS("'"))) {
        break@lab0
      }
      ket = cursor
      sliceDel()
    }
    cursor = v_1
    var v_2 = cursor
    lab1@ for (_b in 0..0) {
      bra = cursor
      if (!(eqS("y"))) {
        break@lab1
      }
      ket = cursor
      sliceFrom("Y")
      B_Y_found = true
    }
    cursor = v_2
    var v_3 = cursor
    lab2@ for (_b in 0..0) {
      wloop1@ while (true) {
        var v_4 = cursor
        lab3@ for (_b in 0..0) {
          golab4@ while (true) {
            var v_5 = cursor
            lab5@ for (_b in 0..0) {
              if (!(inGrouping(g_v, 97, 121))) {
                break@lab5
              }
              bra = cursor
              if (!(eqS("y"))) {
                break@lab5
              }
              ket = cursor
              cursor = v_5
              break@golab4
            }
            cursor = v_5
            if (cursor >= limit) {
              break@lab3
            }
            cursor++
          }
          sliceFrom("Y")
          B_Y_found = true
          continue@wloop1
        }
        cursor = v_4
        break@wloop1
      }
    }
    cursor = v_3
    return true
  }
  private fun r_mark_regions(): Boolean {
    I_p1 = limit
    I_p2 = limit
    var v_1 = cursor
    lab0@ for (_b in 0..0) {
      lab1@ for (_b in 0..0) {
        var v_2 = cursor
        lab2@ for (_b in 0..0) {
          if (findAmong(a_0) == 0) {
            break@lab2
          }
          break@lab1
        }
        cursor = v_2
        golab3@ while (true) {
          lab4@ for (_b in 0..0) {
            if (!(inGrouping(g_v, 97, 121))) {
              break@lab4
            }
            break@golab3
          }
          if (cursor >= limit) {
            break@lab0
          }
          cursor++
        }
        golab5@ while (true) {
          lab6@ for (_b in 0..0) {
            if (!(outGrouping(g_v, 97, 121))) {
              break@lab6
            }
            break@golab5
          }
          if (cursor >= limit) {
            break@lab0
          }
          cursor++
        }
      }
      I_p1 = cursor
      golab7@ while (true) {
        lab8@ for (_b in 0..0) {
          if (!(inGrouping(g_v, 97, 121))) {
            break@lab8
          }
          break@golab7
        }
        if (cursor >= limit) {
          break@lab0
        }
        cursor++
      }
      golab9@ while (true) {
        lab10@ for (_b in 0..0) {
          if (!(outGrouping(g_v, 97, 121))) {
            break@lab10
          }
          break@golab9
        }
        if (cursor >= limit) {
          break@lab0
        }
        cursor++
      }
      I_p2 = cursor
    }
    cursor = v_1
    return true
  }
  private fun r_shortv(): Boolean {
    lab0@ for (_b in 0..0) {
      var v_1 = limit - cursor
      lab1@ for (_b in 0..0) {
        if (!(outGroupingB(g_v_WXY, 89, 121))) {
          break@lab1
        }
        if (!(inGroupingB(g_v, 97, 121))) {
          break@lab1
        }
        if (!(outGroupingB(g_v, 97, 121))) {
          break@lab1
        }
        break@lab0
      }
      cursor = limit - v_1
      if (!(outGroupingB(g_v, 97, 121))) {
        return false
      }
      if (!(inGroupingB(g_v, 97, 121))) {
        return false
      }
      if (cursor > limitBackward) {
        return false
      }
    }
    return true
  }
  private fun r_R1(): Boolean {
    return I_p1 <= cursor
  }
  private fun r_R2(): Boolean {
    return I_p2 <= cursor
  }
  private fun r_Step_1a(): Boolean {
    var among_var = 0
    var v_1 = limit - cursor
    lab0@ for (_b in 0..0) {
      ket = cursor
      if (findAmongB(a_1) == 0) {
        cursor = limit - v_1
        break@lab0
      }
      bra = cursor
      sliceDel()
    }
    ket = cursor
    among_var = findAmongB(a_2)
    if (among_var == 0) {
      return false
    }
    bra = cursor
    when (among_var) {
      1 -> {
        sliceFrom("ss")
      }
      2 -> {
        lab1@ for (_b in 0..0) {
          var v_2 = limit - cursor
          lab2@ for (_b in 0..0) {
            if (true) {
              var c = cursor - 2
              if (c < limitBackward) {
                break@lab2
              }
              cursor = c
            }
            sliceFrom("i")
            break@lab1
          }
          cursor = limit - v_2
          sliceFrom("ie")
        }
      }
      3 -> {
        if (cursor <= limitBackward) {
          return false
        }
        cursor--
        golab3@ while (true) {
          lab4@ for (_b in 0..0) {
            if (!(inGroupingB(g_v, 97, 121))) {
              break@lab4
            }
            break@golab3
          }
          if (cursor <= limitBackward) {
            return false
          }
          cursor--
        }
        sliceDel()
      }
    }
    return true
  }
  private fun r_Step_1b(): Boolean {
    var among_var = 0
    ket = cursor
    among_var = findAmongB(a_4)
    if (among_var == 0) {
      return false
    }
    bra = cursor
    when (among_var) {
      1 -> {
        if (!r_R1()) {
          return false
        }
        sliceFrom("ee")
      }
      2 -> {
        var v_1 = limit - cursor
        golab0@ while (true) {
          lab1@ for (_b in 0..0) {
            if (!(inGroupingB(g_v, 97, 121))) {
              break@lab1
            }
            break@golab0
          }
          if (cursor <= limitBackward) {
            return false
          }
          cursor--
        }
        cursor = limit - v_1
        sliceDel()
        ket = cursor
        bra = cursor
        var v_3 = limit - cursor
        among_var = findAmongB(a_3)
        when (among_var) {
          1 -> {
            sliceFrom("e")
            return false
          }
          2 -> {
            if (true) {
              var v_4 = limit - cursor
              lab2@ for (_b in 0..0) {
                if (!(inGroupingB(g_aeo, 97, 111))) {
                  break@lab2
                }
                if (cursor > limitBackward) {
                  break@lab2
                }
                return false
              }
              cursor = limit - v_4
            }
          }
          3 -> {
            if (cursor != I_p1) {
              return false
            }
            var v_5 = limit - cursor
            if (!r_shortv()) {
              return false
            }
            cursor = limit - v_5
            sliceFrom("e")
            return false
          }
        }
        cursor = limit - v_3
        ket = cursor
        if (cursor <= limitBackward) {
          return false
        }
        cursor--
        bra = cursor
        sliceDel()
      }
    }
    return true
  }
  private fun r_Step_1c(): Boolean {
    ket = cursor
    lab0@ for (_b in 0..0) {
      var v_1 = limit - cursor
      lab1@ for (_b in 0..0) {
        if (!(eqSB("y"))) {
          break@lab1
        }
        break@lab0
      }
      cursor = limit - v_1
      if (!(eqSB("Y"))) {
        return false
      }
    }
    bra = cursor
    if (!(outGroupingB(g_v, 97, 121))) {
      return false
    }
    lab2@ for (_b in 0..0) {
      if (cursor > limitBackward) {
        break@lab2
      }
      return false
    }
    sliceFrom("i")
    return true
  }
  private fun r_Step_2(): Boolean {
    var among_var = 0
    ket = cursor
    among_var = findAmongB(a_5)
    if (among_var == 0) {
      return false
    }
    bra = cursor
    if (!r_R1()) {
      return false
    }
    when (among_var) {
      1 -> {
        sliceFrom("tion")
      }
      2 -> {
        sliceFrom("ence")
      }
      3 -> {
        sliceFrom("ance")
      }
      4 -> {
        sliceFrom("able")
      }
      5 -> {
        sliceFrom("ent")
      }
      6 -> {
        sliceFrom("ize")
      }
      7 -> {
        sliceFrom("ate")
      }
      8 -> {
        sliceFrom("al")
      }
      9 -> {
        sliceFrom("ful")
      }
      10 -> {
        sliceFrom("ous")
      }
      11 -> {
        sliceFrom("ive")
      }
      12 -> {
        sliceFrom("ble")
      }
      13 -> {
        if (!(eqSB("l"))) {
          return false
        }
        sliceFrom("og")
      }
      14 -> {
        sliceFrom("less")
      }
      15 -> {
        if (!(inGroupingB(g_valid_LI, 99, 116))) {
          return false
        }
        sliceDel()
      }
    }
    return true
  }
  private fun r_Step_3(): Boolean {
    var among_var = 0
    ket = cursor
    among_var = findAmongB(a_6)
    if (among_var == 0) {
      return false
    }
    bra = cursor
    if (!r_R1()) {
      return false
    }
    when (among_var) {
      1 -> {
        sliceFrom("tion")
      }
      2 -> {
        sliceFrom("ate")
      }
      3 -> {
        sliceFrom("al")
      }
      4 -> {
        sliceFrom("ic")
      }
      5 -> {
        sliceDel()
      }
      6 -> {
        if (!r_R2()) {
          return false
        }
        sliceDel()
      }
    }
    return true
  }
  private fun r_Step_4(): Boolean {
    var among_var = 0
    ket = cursor
    among_var = findAmongB(a_7)
    if (among_var == 0) {
      return false
    }
    bra = cursor
    if (!r_R2()) {
      return false
    }
    when (among_var) {
      1 -> {
        sliceDel()
      }
      2 -> {
        lab0@ for (_b in 0..0) {
          var v_1 = limit - cursor
          lab1@ for (_b in 0..0) {
            if (!(eqSB("s"))) {
              break@lab1
            }
            break@lab0
          }
          cursor = limit - v_1
          if (!(eqSB("t"))) {
            return false
          }
        }
        sliceDel()
      }
    }
    return true
  }
  private fun r_Step_5(): Boolean {
    var among_var = 0
    ket = cursor
    among_var = findAmongB(a_8)
    if (among_var == 0) {
      return false
    }
    bra = cursor
    when (among_var) {
      1 -> {
        lab0@ for (_b in 0..0) {
          var v_1 = limit - cursor
          lab1@ for (_b in 0..0) {
            if (!r_R2()) {
              break@lab1
            }
            break@lab0
          }
          cursor = limit - v_1
          if (!r_R1()) {
            return false
          }
          if (true) {
            var v_2 = limit - cursor
            lab2@ for (_b in 0..0) {
              if (!r_shortv()) {
                break@lab2
              }
              return false
            }
            cursor = limit - v_2
          }
        }
        sliceDel()
      }
      2 -> {
        if (!r_R2()) {
          return false
        }
        if (!(eqSB("l"))) {
          return false
        }
        sliceDel()
      }
    }
    return true
  }
  private fun r_exception2(): Boolean {
    ket = cursor
    if (findAmongB(a_9) == 0) {
      return false
    }
    bra = cursor
    if (cursor > limitBackward) {
      return false
    }
    return true
  }
  private fun r_exception1(): Boolean {
    var among_var = 0
    bra = cursor
    among_var = findAmong(a_10)
    if (among_var == 0) {
      return false
    }
    ket = cursor
    if (cursor < limit) {
      return false
    }
    when (among_var) {
      1 -> {
        sliceFrom("ski")
      }
      2 -> {
        sliceFrom("sky")
      }
      3 -> {
        sliceFrom("die")
      }
      4 -> {
        sliceFrom("lie")
      }
      5 -> {
        sliceFrom("tie")
      }
      6 -> {
        sliceFrom("idl")
      }
      7 -> {
        sliceFrom("gentl")
      }
      8 -> {
        sliceFrom("ugli")
      }
      9 -> {
        sliceFrom("earli")
      }
      10 -> {
        sliceFrom("onli")
      }
      11 -> {
        sliceFrom("singl")
      }
    }
    return true
  }
  private fun r_postlude(): Boolean {
    if (!(B_Y_found)) {
      return false
    }
    wloop2@ while (true) {
      var v_1 = cursor
      lab0@ for (_b in 0..0) {
        golab1@ while (true) {
          var v_2 = cursor
          lab2@ for (_b in 0..0) {
            bra = cursor
            if (!(eqS("Y"))) {
              break@lab2
            }
            ket = cursor
            cursor = v_2
            break@golab1
          }
          cursor = v_2
          if (cursor >= limit) {
            break@lab0
          }
          cursor++
        }
        sliceFrom("y")
        continue@wloop2
      }
      cursor = v_1
      break@wloop2
    }
    return true
  }
  override fun stem(): Boolean {
    lab0@ for (_b in 0..0) {
      var v_1 = cursor
      lab1@ for (_b in 0..0) {
        if (!r_exception1()) {
          break@lab1
        }
        break@lab0
      }
      cursor = v_1
      lab2@ for (_b in 0..0) {
        if (true) {
          var v_2 = cursor
          lab3@ for (_b in 0..0) {
            if (true) {
              var c = cursor + 3
              if (c > limit) {
                break@lab3
              }
              cursor = c
            }
            break@lab2
          }
          cursor = v_2
        }
        break@lab0
      }
      cursor = v_1
      r_prelude()
      r_mark_regions()
      limitBackward = cursor
      cursor = limit
      var v_5 = limit - cursor
      r_Step_1a()
      cursor = limit - v_5
      lab4@ for (_b in 0..0) {
        var v_6 = limit - cursor
        lab5@ for (_b in 0..0) {
          if (!r_exception2()) {
            break@lab5
          }
          break@lab4
        }
        cursor = limit - v_6
        var v_7 = limit - cursor
        r_Step_1b()
        cursor = limit - v_7
        var v_8 = limit - cursor
        r_Step_1c()
        cursor = limit - v_8
        var v_9 = limit - cursor
        r_Step_2()
        cursor = limit - v_9
        var v_10 = limit - cursor
        r_Step_3()
        cursor = limit - v_10
        var v_11 = limit - cursor
        r_Step_4()
        cursor = limit - v_11
        var v_12 = limit - cursor
        r_Step_5()
        cursor = limit - v_12
      }
      cursor = limitBackward
      var v_13 = cursor
      r_postlude()
      cursor = v_13
    }
    return true
  }
}

internal class GermanSnowballStemmer : SnowballProgram() {
    private val a_0 = arrayOf(
    Among("", -1, 5),
    Among("ae", 0, 2),
    Among("oe", 0, 3),
    Among("qu", 0, -1),
    Among("ue", 0, 4),
    Among("\u00DF", 0, 1)
    )
    private val a_1 = arrayOf(
    Among("", -1, 5),
    Among("U", 0, 2),
    Among("Y", 0, 1),
    Among("\u00E4", 0, 3),
    Among("\u00F6", 0, 4),
    Among("\u00FC", 0, 2)
    )
    private val a_2 = arrayOf(
    Among("e", -1, 3),
    Among("em", -1, 1),
    Among("en", -1, 3),
    Among("ern", -1, 2),
    Among("er", -1, 2),
    Among("s", -1, 4),
    Among("es", 5, 3)
    )
    private val a_3 = arrayOf(
    Among("en", -1, 1), Among("er", -1, 1), Among("st", -1, 2), Among("est", 2, 1)
    )
    private val a_4 = arrayOf(
Among("ig", -1, 1), Among("lich", -1, 1)
    )
    private val a_5 = arrayOf(
    Among("end", -1, 1),
    Among("ig", -1, 2),
    Among("ung", -1, 1),
    Among("lich", -1, 3),
    Among("isch", -1, 2),
    Among("ik", -1, 2),
    Among("heit", -1, 3),
    Among("keit", -1, 4)
    )
    private val g_v = charArrayOf(Char(17), Char(65), Char(16), Char(1), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(8), Char(0), Char(32), Char(8))
    private val g_s_ending = charArrayOf(Char(117), Char(30), Char(5))
    private val g_st_ending = charArrayOf(Char(117), Char(30), Char(4))
    private var I_x: Int = 0
    private var I_p2: Int = 0
    private var I_p1: Int = 0
  private fun r_prelude(): Boolean {
    var among_var = 0
    var v_1 = cursor
    wloop1@ while (true) {
      var v_2 = cursor
      lab0@ for (_b in 0..0) {
        golab1@ while (true) {
          var v_3 = cursor
          lab2@ for (_b in 0..0) {
            if (!(inGrouping(g_v, 97, 252))) {
              break@lab2
            }
            bra = cursor
            lab3@ for (_b in 0..0) {
              var v_4 = cursor
              lab4@ for (_b in 0..0) {
                if (!(eqS("u"))) {
                  break@lab4
                }
                ket = cursor
                if (!(inGrouping(g_v, 97, 252))) {
                  break@lab4
                }
                sliceFrom("U")
                break@lab3
              }
              cursor = v_4
              if (!(eqS("y"))) {
                break@lab2
              }
              ket = cursor
              if (!(inGrouping(g_v, 97, 252))) {
                break@lab2
              }
              sliceFrom("Y")
            }
            cursor = v_3
            break@golab1
          }
          cursor = v_3
          if (cursor >= limit) {
            break@lab0
          }
          cursor++
        }
        continue@wloop1
      }
      cursor = v_2
      break@wloop1
    }
    cursor = v_1
    wloop2@ while (true) {
      var v_5 = cursor
      lab5@ for (_b in 0..0) {
        bra = cursor
        among_var = findAmong(a_0)
        ket = cursor
        when (among_var) {
          1 -> {
            sliceFrom("ss")
          }
          2 -> {
            sliceFrom("\u00E4")
          }
          3 -> {
            sliceFrom("\u00F6")
          }
          4 -> {
            sliceFrom("\u00FC")
          }
          5 -> {
            if (cursor >= limit) {
              break@lab5
            }
            cursor++
          }
        }
        continue@wloop2
      }
      cursor = v_5
      break@wloop2
    }
    return true
  }
  private fun r_mark_regions(): Boolean {
    I_p1 = limit
    I_p2 = limit
    var v_1 = cursor
    if (true) {
      var c = cursor + 3
      if (c > limit) {
        return false
      }
      cursor = c
    }
    I_x = cursor
    cursor = v_1
    golab0@ while (true) {
      lab1@ for (_b in 0..0) {
        if (!(inGrouping(g_v, 97, 252))) {
          break@lab1
        }
        break@golab0
      }
      if (cursor >= limit) {
        return false
      }
      cursor++
    }
    golab2@ while (true) {
      lab3@ for (_b in 0..0) {
        if (!(outGrouping(g_v, 97, 252))) {
          break@lab3
        }
        break@golab2
      }
      if (cursor >= limit) {
        return false
      }
      cursor++
    }
    I_p1 = cursor
    lab4@ for (_b in 0..0) {
      if (I_p1 >= I_x) {
        break@lab4
      }
      I_p1 = I_x
    }
    golab5@ while (true) {
      lab6@ for (_b in 0..0) {
        if (!(inGrouping(g_v, 97, 252))) {
          break@lab6
        }
        break@golab5
      }
      if (cursor >= limit) {
        return false
      }
      cursor++
    }
    golab7@ while (true) {
      lab8@ for (_b in 0..0) {
        if (!(outGrouping(g_v, 97, 252))) {
          break@lab8
        }
        break@golab7
      }
      if (cursor >= limit) {
        return false
      }
      cursor++
    }
    I_p2 = cursor
    return true
  }
  private fun r_postlude(): Boolean {
    var among_var = 0
    wloop3@ while (true) {
      var v_1 = cursor
      lab0@ for (_b in 0..0) {
        bra = cursor
        among_var = findAmong(a_1)
        ket = cursor
        when (among_var) {
          1 -> {
            sliceFrom("y")
          }
          2 -> {
            sliceFrom("u")
          }
          3 -> {
            sliceFrom("a")
          }
          4 -> {
            sliceFrom("o")
          }
          5 -> {
            if (cursor >= limit) {
              break@lab0
            }
            cursor++
          }
        }
        continue@wloop3
      }
      cursor = v_1
      break@wloop3
    }
    return true
  }
  private fun r_R1(): Boolean {
    return I_p1 <= cursor
  }
  private fun r_R2(): Boolean {
    return I_p2 <= cursor
  }
  private fun r_standard_suffix(): Boolean {
    var among_var = 0
    var v_1 = limit - cursor
    lab0@ for (_b in 0..0) {
      ket = cursor
      among_var = findAmongB(a_2)
      if (among_var == 0) {
        break@lab0
      }
      bra = cursor
      if (!r_R1()) {
        break@lab0
      }
      when (among_var) {
        1 -> {
          if (true) {
            var v_2 = limit - cursor
            lab1@ for (_b in 0..0) {
              if (!(eqSB("syst"))) {
                break@lab1
              }
              break@lab0
            }
            cursor = limit - v_2
          }
          sliceDel()
        }
        2 -> {
          sliceDel()
        }
        3 -> {
          sliceDel()
          var v_3 = limit - cursor
          lab2@ for (_b in 0..0) {
            ket = cursor
            if (!(eqSB("s"))) {
              cursor = limit - v_3
              break@lab2
            }
            bra = cursor
            if (!(eqSB("nis"))) {
              cursor = limit - v_3
              break@lab2
            }
            sliceDel()
          }
        }
        4 -> {
          if (!(inGroupingB(g_s_ending, 98, 116))) {
            break@lab0
          }
          sliceDel()
        }
      }
    }
    cursor = limit - v_1
    var v_4 = limit - cursor
    lab3@ for (_b in 0..0) {
      ket = cursor
      among_var = findAmongB(a_3)
      if (among_var == 0) {
        break@lab3
      }
      bra = cursor
      if (!r_R1()) {
        break@lab3
      }
      when (among_var) {
        1 -> {
          sliceDel()
        }
        2 -> {
          if (!(inGroupingB(g_st_ending, 98, 116))) {
            break@lab3
          }
          if (true) {
            var c = cursor - 3
            if (c < limitBackward) {
              break@lab3
            }
            cursor = c
          }
          sliceDel()
        }
      }
    }
    cursor = limit - v_4
    var v_5 = limit - cursor
    lab4@ for (_b in 0..0) {
      ket = cursor
      among_var = findAmongB(a_5)
      if (among_var == 0) {
        break@lab4
      }
      bra = cursor
      if (!r_R2()) {
        break@lab4
      }
      when (among_var) {
        1 -> {
          sliceDel()
          var v_6 = limit - cursor
          lab5@ for (_b in 0..0) {
            ket = cursor
            if (!(eqSB("ig"))) {
              cursor = limit - v_6
              break@lab5
            }
            bra = cursor
            if (true) {
              var v_7 = limit - cursor
              lab6@ for (_b in 0..0) {
                if (!(eqSB("e"))) {
                  break@lab6
                }
                cursor = limit - v_6
                break@lab5
              }
              cursor = limit - v_7
            }
            if (!r_R2()) {
              cursor = limit - v_6
              break@lab5
            }
            sliceDel()
          }
        }
        2 -> {
          if (true) {
            var v_8 = limit - cursor
            lab7@ for (_b in 0..0) {
              if (!(eqSB("e"))) {
                break@lab7
              }
              break@lab4
            }
            cursor = limit - v_8
          }
          sliceDel()
        }
        3 -> {
          sliceDel()
          var v_9 = limit - cursor
          lab8@ for (_b in 0..0) {
            ket = cursor
            lab9@ for (_b in 0..0) {
              var v_10 = limit - cursor
              lab10@ for (_b in 0..0) {
                if (!(eqSB("er"))) {
                  break@lab10
                }
                break@lab9
              }
              cursor = limit - v_10
              if (!(eqSB("en"))) {
                cursor = limit - v_9
                break@lab8
              }
            }
            bra = cursor
            if (!r_R1()) {
              cursor = limit - v_9
              break@lab8
            }
            sliceDel()
          }
        }
        4 -> {
          sliceDel()
          var v_11 = limit - cursor
          lab11@ for (_b in 0..0) {
            ket = cursor
            if (findAmongB(a_4) == 0) {
              cursor = limit - v_11
              break@lab11
            }
            bra = cursor
            if (!r_R2()) {
              cursor = limit - v_11
              break@lab11
            }
            sliceDel()
          }
        }
      }
    }
    cursor = limit - v_5
    return true
  }
  override fun stem(): Boolean {
    var v_1 = cursor
    r_prelude()
    cursor = v_1
    var v_2 = cursor
    r_mark_regions()
    cursor = v_2
    limitBackward = cursor
    cursor = limit
    r_standard_suffix()
    cursor = limitBackward
    var v_4 = cursor
    r_postlude()
    cursor = v_4
    return true
  }
}

internal class FrenchSnowballStemmer : SnowballProgram() {
    private val a_0 = arrayOf(
    Among("col", -1, -1), Among("par", -1, -1), Among("tap", -1, -1)
    )
    private val a_1 = arrayOf(
    Among("", -1, 7),
    Among("H", 0, 6),
    Among("He", 1, 4),
    Among("Hi", 1, 5),
    Among("I", 0, 1),
    Among("U", 0, 2),
    Among("Y", 0, 3)
    )
    private val a_2 = arrayOf(
    Among("iqU", -1, 3),
    Among("abl", -1, 3),
    Among("I\u00E8r", -1, 4),
    Among("i\u00E8r", -1, 4),
    Among("eus", -1, 2),
    Among("iv", -1, 1)
    )
    private val a_3 = arrayOf(
    Among("ic", -1, 2), Among("abil", -1, 1), Among("iv", -1, 3)
    )
    private val a_4 = arrayOf(
    Among("iqUe", -1, 1),
    Among("atrice", -1, 2),
    Among("ance", -1, 1),
    Among("ence", -1, 5),
    Among("logie", -1, 3),
    Among("able", -1, 1),
    Among("isme", -1, 1),
    Among("euse", -1, 11),
    Among("iste", -1, 1),
    Among("ive", -1, 8),
    Among("if", -1, 8),
    Among("usion", -1, 4),
    Among("ation", -1, 2),
    Among("ution", -1, 4),
    Among("ateur", -1, 2),
    Among("iqUes", -1, 1),
    Among("atrices", -1, 2),
    Among("ances", -1, 1),
    Among("ences", -1, 5),
    Among("logies", -1, 3),
    Among("ables", -1, 1),
    Among("ismes", -1, 1),
    Among("euses", -1, 11),
    Among("istes", -1, 1),
    Among("ives", -1, 8),
    Among("ifs", -1, 8),
    Among("usions", -1, 4),
    Among("ations", -1, 2),
    Among("utions", -1, 4),
    Among("ateurs", -1, 2),
    Among("ments", -1, 15),
    Among("ements", 30, 6),
    Among("issements", 31, 12),
    Among("it\u00E9s", -1, 7),
    Among("ment", -1, 15),
    Among("ement", 34, 6),
    Among("issement", 35, 12),
    Among("amment", 34, 13),
    Among("emment", 34, 14),
    Among("aux", -1, 10),
    Among("eaux", 39, 9),
    Among("eux", -1, 1),
    Among("it\u00E9", -1, 7)
    )
    private val a_5 = arrayOf(
    Among("ira", -1, 1),
    Among("ie", -1, 1),
    Among("isse", -1, 1),
    Among("issante", -1, 1),
    Among("i", -1, 1),
    Among("irai", 4, 1),
    Among("ir", -1, 1),
    Among("iras", -1, 1),
    Among("ies", -1, 1),
    Among("\u00EEmes", -1, 1),
    Among("isses", -1, 1),
    Among("issantes", -1, 1),
    Among("\u00EEtes", -1, 1),
    Among("is", -1, 1),
    Among("irais", 13, 1),
    Among("issais", 13, 1),
    Among("irions", -1, 1),
    Among("issions", -1, 1),
    Among("irons", -1, 1),
    Among("issons", -1, 1),
    Among("issants", -1, 1),
    Among("it", -1, 1),
    Among("irait", 21, 1),
    Among("issait", 21, 1),
    Among("issant", -1, 1),
    Among("iraIent", -1, 1),
    Among("issaIent", -1, 1),
    Among("irent", -1, 1),
    Among("issent", -1, 1),
    Among("iront", -1, 1),
    Among("\u00EEt", -1, 1),
    Among("iriez", -1, 1),
    Among("issiez", -1, 1),
    Among("irez", -1, 1),
    Among("issez", -1, 1)
    )
    private val a_6 = arrayOf(
    Among("a", -1, 3),
    Among("era", 0, 2),
    Among("asse", -1, 3),
    Among("ante", -1, 3),
    Among("\u00E9e", -1, 2),
    Among("ai", -1, 3),
    Among("erai", 5, 2),
    Among("er", -1, 2),
    Among("as", -1, 3),
    Among("eras", 8, 2),
    Among("\u00E2mes", -1, 3),
    Among("asses", -1, 3),
    Among("antes", -1, 3),
    Among("\u00E2tes", -1, 3),
    Among("\u00E9es", -1, 2),
    Among("ais", -1, 3),
    Among("erais", 15, 2),
    Among("ions", -1, 1),
    Among("erions", 17, 2),
    Among("assions", 17, 3),
    Among("erons", -1, 2),
    Among("ants", -1, 3),
    Among("\u00E9s", -1, 2),
    Among("ait", -1, 3),
    Among("erait", 23, 2),
    Among("ant", -1, 3),
    Among("aIent", -1, 3),
    Among("eraIent", 26, 2),
    Among("\u00E8rent", -1, 2),
    Among("assent", -1, 3),
    Among("eront", -1, 2),
    Among("\u00E2t", -1, 3),
    Among("ez", -1, 2),
    Among("iez", 32, 2),
    Among("eriez", 33, 2),
    Among("assiez", 33, 3),
    Among("erez", 32, 2),
    Among("\u00E9", -1, 2)
    )
    private val a_7 = arrayOf(
    Among("e", -1, 3),
    Among("I\u00E8re", 0, 2),
    Among("i\u00E8re", 0, 2),
    Among("ion", -1, 1),
    Among("Ier", -1, 2),
    Among("ier", -1, 2)
    )
    private val a_8 = arrayOf(
    Among("ell", -1, -1),
    Among("eill", -1, -1),
    Among("enn", -1, -1),
    Among("onn", -1, -1),
    Among("ett", -1, -1)
    )
    private val g_v = charArrayOf(Char(17), Char(65), Char(16), Char(1), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(128), Char(130), Char(103), Char(8), Char(5))
    private val g_keep_with_s = charArrayOf(Char(1), Char(65), Char(20), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(0), Char(128))
    private var I_p2: Int = 0
    private var I_p1: Int = 0
    private var I_pV: Int = 0
  private fun r_prelude(): Boolean {
    wloop1@ while (true) {
      var v_1 = cursor
      lab0@ for (_b in 0..0) {
        golab1@ while (true) {
          var v_2 = cursor
          lab2@ for (_b in 0..0) {
            lab3@ for (_b in 0..0) {
              var v_3 = cursor
              lab4@ for (_b in 0..0) {
                if (!(inGrouping(g_v, 97, 251))) {
                  break@lab4
                }
                bra = cursor
                lab5@ for (_b in 0..0) {
                  var v_4 = cursor
                  lab6@ for (_b in 0..0) {
                    if (!(eqS("u"))) {
                      break@lab6
                    }
                    ket = cursor
                    if (!(inGrouping(g_v, 97, 251))) {
                      break@lab6
                    }
                    sliceFrom("U")
                    break@lab5
                  }
                  cursor = v_4
                  lab7@ for (_b in 0..0) {
                    if (!(eqS("i"))) {
                      break@lab7
                    }
                    ket = cursor
                    if (!(inGrouping(g_v, 97, 251))) {
                      break@lab7
                    }
                    sliceFrom("I")
                    break@lab5
                  }
                  cursor = v_4
                  if (!(eqS("y"))) {
                    break@lab4
                  }
                  ket = cursor
                  sliceFrom("Y")
                }
                break@lab3
              }
              cursor = v_3
              lab8@ for (_b in 0..0) {
                bra = cursor
                if (!(eqS("\u00EB"))) {
                  break@lab8
                }
                ket = cursor
                sliceFrom("He")
                break@lab3
              }
              cursor = v_3
              lab9@ for (_b in 0..0) {
                bra = cursor
                if (!(eqS("\u00EF"))) {
                  break@lab9
                }
                ket = cursor
                sliceFrom("Hi")
                break@lab3
              }
              cursor = v_3
              lab10@ for (_b in 0..0) {
                bra = cursor
                if (!(eqS("y"))) {
                  break@lab10
                }
                ket = cursor
                if (!(inGrouping(g_v, 97, 251))) {
                  break@lab10
                }
                sliceFrom("Y")
                break@lab3
              }
              cursor = v_3
              if (!(eqS("q"))) {
                break@lab2
              }
              bra = cursor
              if (!(eqS("u"))) {
                break@lab2
              }
              ket = cursor
              sliceFrom("U")
            }
            cursor = v_2
            break@golab1
          }
          cursor = v_2
          if (cursor >= limit) {
            break@lab0
          }
          cursor++
        }
        continue@wloop1
      }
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
    lab0@ for (_b in 0..0) {
      lab1@ for (_b in 0..0) {
        var v_2 = cursor
        lab2@ for (_b in 0..0) {
          if (!(inGrouping(g_v, 97, 251))) {
            break@lab2
          }
          if (!(inGrouping(g_v, 97, 251))) {
            break@lab2
          }
          if (cursor >= limit) {
            break@lab2
          }
          cursor++
          break@lab1
        }
        cursor = v_2
        lab3@ for (_b in 0..0) {
          if (findAmong(a_0) == 0) {
            break@lab3
          }
          break@lab1
        }
        cursor = v_2
        if (cursor >= limit) {
          break@lab0
        }
        cursor++
        golab4@ while (true) {
          lab5@ for (_b in 0..0) {
            if (!(inGrouping(g_v, 97, 251))) {
              break@lab5
            }
            break@golab4
          }
          if (cursor >= limit) {
            break@lab0
          }
          cursor++
        }
      }
      I_pV = cursor
    }
    cursor = v_1
    var v_4 = cursor
    lab6@ for (_b in 0..0) {
      golab7@ while (true) {
        lab8@ for (_b in 0..0) {
          if (!(inGrouping(g_v, 97, 251))) {
            break@lab8
          }
          break@golab7
        }
        if (cursor >= limit) {
          break@lab6
        }
        cursor++
      }
      golab9@ while (true) {
        lab10@ for (_b in 0..0) {
          if (!(outGrouping(g_v, 97, 251))) {
            break@lab10
          }
          break@golab9
        }
        if (cursor >= limit) {
          break@lab6
        }
        cursor++
      }
      I_p1 = cursor
      golab11@ while (true) {
        lab12@ for (_b in 0..0) {
          if (!(inGrouping(g_v, 97, 251))) {
            break@lab12
          }
          break@golab11
        }
        if (cursor >= limit) {
          break@lab6
        }
        cursor++
      }
      golab13@ while (true) {
        lab14@ for (_b in 0..0) {
          if (!(outGrouping(g_v, 97, 251))) {
            break@lab14
          }
          break@golab13
        }
        if (cursor >= limit) {
          break@lab6
        }
        cursor++
      }
      I_p2 = cursor
    }
    cursor = v_4
    return true
  }
  private fun r_postlude(): Boolean {
    var among_var = 0
    wloop2@ while (true) {
      var v_1 = cursor
      lab0@ for (_b in 0..0) {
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
            sliceFrom("y")
          }
          4 -> {
            sliceFrom("\u00EB")
          }
          5 -> {
            sliceFrom("\u00EF")
          }
          6 -> {
            sliceDel()
          }
          7 -> {
            if (cursor >= limit) {
              break@lab0
            }
            cursor++
          }
        }
        continue@wloop2
      }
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
    var among_var = 0
    ket = cursor
    among_var = findAmongB(a_4)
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
        lab0@ for (_b in 0..0) {
          ket = cursor
          if (!(eqSB("ic"))) {
            cursor = limit - v_1
            break@lab0
          }
          bra = cursor
          lab1@ for (_b in 0..0) {
            var v_2 = limit - cursor
            lab2@ for (_b in 0..0) {
              if (!r_R2()) {
                break@lab2
              }
              sliceDel()
              break@lab1
            }
            cursor = limit - v_2
            sliceFrom("iqU")
          }
        }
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
        sliceFrom("ent")
      }
      6 -> {
        if (!r_RV()) {
          return false
        }
        sliceDel()
        var v_3 = limit - cursor
        lab3@ for (_b in 0..0) {
          ket = cursor
          among_var = findAmongB(a_2)
          if (among_var == 0) {
            cursor = limit - v_3
            break@lab3
          }
          bra = cursor
          when (among_var) {
            1 -> {
              if (!r_R2()) {
                cursor = limit - v_3
                break@lab3
              }
              sliceDel()
              ket = cursor
              if (!(eqSB("at"))) {
                cursor = limit - v_3
                break@lab3
              }
              bra = cursor
              if (!r_R2()) {
                cursor = limit - v_3
                break@lab3
              }
              sliceDel()
            }
            2 -> {
              lab4@ for (_b in 0..0) {
                var v_4 = limit - cursor
                lab5@ for (_b in 0..0) {
                  if (!r_R2()) {
                    break@lab5
                  }
                  sliceDel()
                  break@lab4
                }
                cursor = limit - v_4
                if (!r_R1()) {
                  cursor = limit - v_3
                  break@lab3
                }
                sliceFrom("eux")
              }
            }
            3 -> {
              if (!r_R2()) {
                cursor = limit - v_3
                break@lab3
              }
              sliceDel()
            }
            4 -> {
              if (!r_RV()) {
                cursor = limit - v_3
                break@lab3
              }
              sliceFrom("i")
            }
          }
        }
      }
      7 -> {
        if (!r_R2()) {
          return false
        }
        sliceDel()
        var v_5 = limit - cursor
        lab6@ for (_b in 0..0) {
          ket = cursor
          among_var = findAmongB(a_3)
          if (among_var == 0) {
            cursor = limit - v_5
            break@lab6
          }
          bra = cursor
          when (among_var) {
            1 -> {
              lab7@ for (_b in 0..0) {
                var v_6 = limit - cursor
                lab8@ for (_b in 0..0) {
                  if (!r_R2()) {
                    break@lab8
                  }
                  sliceDel()
                  break@lab7
                }
                cursor = limit - v_6
                sliceFrom("abl")
              }
            }
            2 -> {
              lab9@ for (_b in 0..0) {
                var v_7 = limit - cursor
                lab10@ for (_b in 0..0) {
                  if (!r_R2()) {
                    break@lab10
                  }
                  sliceDel()
                  break@lab9
                }
                cursor = limit - v_7
                sliceFrom("iqU")
              }
            }
            3 -> {
              if (!r_R2()) {
                cursor = limit - v_5
                break@lab6
              }
              sliceDel()
            }
          }
        }
      }
      8 -> {
        if (!r_R2()) {
          return false
        }
        sliceDel()
        var v_8 = limit - cursor
        lab11@ for (_b in 0..0) {
          ket = cursor
          if (!(eqSB("at"))) {
            cursor = limit - v_8
            break@lab11
          }
          bra = cursor
          if (!r_R2()) {
            cursor = limit - v_8
            break@lab11
          }
          sliceDel()
          ket = cursor
          if (!(eqSB("ic"))) {
            cursor = limit - v_8
            break@lab11
          }
          bra = cursor
          lab12@ for (_b in 0..0) {
            var v_9 = limit - cursor
            lab13@ for (_b in 0..0) {
              if (!r_R2()) {
                break@lab13
              }
              sliceDel()
              break@lab12
            }
            cursor = limit - v_9
            sliceFrom("iqU")
          }
        }
      }
      9 -> {
        sliceFrom("eau")
      }
      10 -> {
        if (!r_R1()) {
          return false
        }
        sliceFrom("al")
      }
      11 -> {
        lab14@ for (_b in 0..0) {
          var v_10 = limit - cursor
          lab15@ for (_b in 0..0) {
            if (!r_R2()) {
              break@lab15
            }
            sliceDel()
            break@lab14
          }
          cursor = limit - v_10
          if (!r_R1()) {
            return false
          }
          sliceFrom("eux")
        }
      }
      12 -> {
        if (!r_R1()) {
          return false
        }
        if (!(outGroupingB(g_v, 97, 251))) {
          return false
        }
        sliceDel()
      }
      13 -> {
        if (!r_RV()) {
          return false
        }
        sliceFrom("ant")
        return false
      }
      14 -> {
        if (!r_RV()) {
          return false
        }
        sliceFrom("ent")
        return false
      }
      15 -> {
        var v_11 = limit - cursor
        if (!(inGroupingB(g_v, 97, 251))) {
          return false
        }
        if (!r_RV()) {
          return false
        }
        cursor = limit - v_11
        sliceDel()
        return false
      }
    }
    return true
  }
  private fun r_i_verb_suffix(): Boolean {
    if (cursor < I_pV) {
      return false
    }
    var v_2 = limitBackward
    limitBackward = I_pV
    ket = cursor
    if (findAmongB(a_5) == 0) {
      limitBackward = v_2
      return false
    }
    bra = cursor
    if (true) {
      var v_3 = limit - cursor
      lab0@ for (_b in 0..0) {
        if (!(eqSB("H"))) {
          break@lab0
        }
        limitBackward = v_2
        return false
      }
      cursor = limit - v_3
    }
    if (!(outGroupingB(g_v, 97, 251))) {
      limitBackward = v_2
      return false
    }
    sliceDel()
    limitBackward = v_2
    return true
  }
  private fun r_verb_suffix(): Boolean {
    var among_var = 0
    if (cursor < I_pV) {
      return false
    }
    var v_2 = limitBackward
    limitBackward = I_pV
    ket = cursor
    among_var = findAmongB(a_6)
    if (among_var == 0) {
      limitBackward = v_2
      return false
    }
    bra = cursor
    when (among_var) {
      1 -> {
        if (!r_R2()) {
          limitBackward = v_2
          return false
        }
        sliceDel()
      }
      2 -> {
        sliceDel()
      }
      3 -> {
        sliceDel()
        var v_3 = limit - cursor
        lab0@ for (_b in 0..0) {
          ket = cursor
          if (!(eqSB("e"))) {
            cursor = limit - v_3
            break@lab0
          }
          bra = cursor
          sliceDel()
        }
      }
    }
    limitBackward = v_2
    return true
  }
  private fun r_residual_suffix(): Boolean {
    var among_var = 0
    var v_1 = limit - cursor
    lab0@ for (_b in 0..0) {
      ket = cursor
      if (!(eqSB("s"))) {
        cursor = limit - v_1
        break@lab0
      }
      bra = cursor
      var v_2 = limit - cursor
      lab1@ for (_b in 0..0) {
        var v_3 = limit - cursor
        lab2@ for (_b in 0..0) {
          if (!(eqSB("Hi"))) {
            break@lab2
          }
          break@lab1
        }
        cursor = limit - v_3
        if (!(outGroupingB(g_keep_with_s, 97, 232))) {
          cursor = limit - v_1
          break@lab0
        }
      }
      cursor = limit - v_2
      sliceDel()
    }
    if (cursor < I_pV) {
      return false
    }
    var v_5 = limitBackward
    limitBackward = I_pV
    ket = cursor
    among_var = findAmongB(a_7)
    if (among_var == 0) {
      limitBackward = v_5
      return false
    }
    bra = cursor
    when (among_var) {
      1 -> {
        if (!r_R2()) {
          limitBackward = v_5
          return false
        }
        lab3@ for (_b in 0..0) {
          var v_6 = limit - cursor
          lab4@ for (_b in 0..0) {
            if (!(eqSB("s"))) {
              break@lab4
            }
            break@lab3
          }
          cursor = limit - v_6
          if (!(eqSB("t"))) {
            limitBackward = v_5
            return false
          }
        }
        sliceDel()
      }
      2 -> {
        sliceFrom("i")
      }
      3 -> {
        sliceDel()
      }
    }
    limitBackward = v_5
    return true
  }
  private fun r_un_double(): Boolean {
    var v_1 = limit - cursor
    if (findAmongB(a_8) == 0) {
      return false
    }
    cursor = limit - v_1
    ket = cursor
    if (cursor <= limitBackward) {
      return false
    }
    cursor--
    bra = cursor
    sliceDel()
    return true
  }
  private fun r_un_accent(): Boolean {
    if (true) {
      var v_1 = 1
      wloop3@ while (true) {
        lab0@ for (_b in 0..0) {
          if (!(outGroupingB(g_v, 97, 251))) {
            break@lab0
          }
          v_1--
          continue@wloop3
        }
        break@wloop3
      }
      if (v_1 > 0) {
        return false
      }
    }
    ket = cursor
    lab1@ for (_b in 0..0) {
      var v_3 = limit - cursor
      lab2@ for (_b in 0..0) {
        if (!(eqSB("\u00E9"))) {
          break@lab2
        }
        break@lab1
      }
      cursor = limit - v_3
      if (!(eqSB("\u00E8"))) {
        return false
      }
    }
    bra = cursor
    sliceFrom("e")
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
    lab0@ for (_b in 0..0) {
      lab1@ for (_b in 0..0) {
        var v_4 = limit - cursor
        lab2@ for (_b in 0..0) {
          var v_5 = limit - cursor
          lab3@ for (_b in 0..0) {
            var v_6 = limit - cursor
            lab4@ for (_b in 0..0) {
              if (!r_standard_suffix()) {
                break@lab4
              }
              break@lab3
            }
            cursor = limit - v_6
            lab5@ for (_b in 0..0) {
              if (!r_i_verb_suffix()) {
                break@lab5
              }
              break@lab3
            }
            cursor = limit - v_6
            if (!r_verb_suffix()) {
              break@lab2
            }
          }
          cursor = limit - v_5
          var v_7 = limit - cursor
          lab6@ for (_b in 0..0) {
            ket = cursor
            lab7@ for (_b in 0..0) {
              var v_8 = limit - cursor
              lab8@ for (_b in 0..0) {
                if (!(eqSB("Y"))) {
                  break@lab8
                }
                bra = cursor
                sliceFrom("i")
                break@lab7
              }
              cursor = limit - v_8
              if (!(eqSB("\u00E7"))) {
                cursor = limit - v_7
                break@lab6
              }
              bra = cursor
              sliceFrom("c")
            }
          }
          break@lab1
        }
        cursor = limit - v_4
        if (!r_residual_suffix()) {
          break@lab0
        }
      }
    }
    cursor = limit - v_3
    var v_9 = limit - cursor
    r_un_double()
    cursor = limit - v_9
    var v_10 = limit - cursor
    r_un_accent()
    cursor = limit - v_10
    cursor = limitBackward
    var v_11 = cursor
    r_postlude()
    cursor = v_11
    return true
  }
}
