package com.oddlyclever.kucene.analysis.icu.tokenattributes

import com.oddlyclever.kucene.analysis.icu.segmentation.SegmentationData

/**
 * ISO 15924 Unicode script constants and lookup helpers backed by Unicode 16.0.0 (`Scripts.txt`
 * and `ScriptExtensions.txt`), matching ICU4J 77.1's `com.ibm.icu.lang.UScript`.
 */
public object UScript {
    /** Invalid or unrecognized script code (`-1`). */
    public const val INVALID_CODE: Int = -1

    /** Common script (`Zyyy`, `0`). */
    public const val COMMON: Int = 0

    /** Inherited script (`Zinh`, `1`). */
    public const val INHERITED: Int = 1

    /** Arabic script (`Arab`, `2`). */
    public const val ARABIC: Int = 2

    /** Armenian script (`Armn`, `3`). */
    public const val ARMENIAN: Int = 3

    /** Bengali script (`Beng`, `4`). */
    public const val BENGALI: Int = 4

    /** Bopomofo script (`Bopo`, `5`). */
    public const val BOPOMOFO: Int = 5

    /** Cherokee script (`Cher`, `6`). */
    public const val CHEROKEE: Int = 6

    /** Coptic script (`Copt`, `7`). */
    public const val COPTIC: Int = 7

    /** Cyrillic script (`Cyrl`, `8`). */
    public const val CYRILLIC: Int = 8

    /** Deseret script (`Dsrt`, `9`). */
    public const val DESERET: Int = 9

    /** Devanagari script (`Deva`, `10`). */
    public const val DEVANAGARI: Int = 10

    /** Ethiopic script (`Ethi`, `11`). */
    public const val ETHIOPIC: Int = 11

    /** Georgian script (`Geor`, `12`). */
    public const val GEORGIAN: Int = 12

    /** Gothic script (`Goth`, `13`). */
    public const val GOTHIC: Int = 13

    /** Greek script (`Grek`, `14`). */
    public const val GREEK: Int = 14

    /** Gujarati script (`Gujr`, `15`). */
    public const val GUJARATI: Int = 15

    /** Gurmukhi script (`Guru`, `16`). */
    public const val GURMUKHI: Int = 16

    /** Han script (`Hani`, `17`). */
    public const val HAN: Int = 17

    /** Hangul script (`Hang`, `18`). */
    public const val HANGUL: Int = 18

    /** Hebrew script (`Hebr`, `19`). */
    public const val HEBREW: Int = 19

    /** Hiragana script (`Hira`, `20`). */
    public const val HIRAGANA: Int = 20

    /** Kannada script (`Knda`, `21`). */
    public const val KANNADA: Int = 21

    /** Katakana script (`Kana`, `22`). */
    public const val KATAKANA: Int = 22

    /** Khmer script (`Khmr`, `23`). */
    public const val KHMER: Int = 23

    /** Lao script (`Laoo`, `24`). */
    public const val LAO: Int = 24

    /** Latin script (`Latn`, `25`). */
    public const val LATIN: Int = 25

    /** Malayalam script (`Mlym`, `26`). */
    public const val MALAYALAM: Int = 26

    /** Mongolian script (`Mong`, `27`). */
    public const val MONGOLIAN: Int = 27

    /** Myanmar script (`Mymr`, `28`). */
    public const val MYANMAR: Int = 28

    /** Ogham script (`Ogam`, `29`). */
    public const val OGHAM: Int = 29

    /** Old Italic script (`Ital`, `30`). */
    public const val OLD_ITALIC: Int = 30

    /** Oriya script (`Orya`, `31`). */
    public const val ORIYA: Int = 31

    /** Runic script (`Runr`, `32`). */
    public const val RUNIC: Int = 32

    /** Sinhala script (`Sinh`, `33`). */
    public const val SINHALA: Int = 33

    /** Syriac script (`Syrc`, `34`). */
    public const val SYRIAC: Int = 34

    /** Tamil script (`Taml`, `35`). */
    public const val TAMIL: Int = 35

    /** Telugu script (`Telu`, `36`). */
    public const val TELUGU: Int = 36

    /** Thaana script (`Thaa`, `37`). */
    public const val THAANA: Int = 37

    /** Thai script (`Thai`, `38`). */
    public const val THAI: Int = 38

    /** Tibetan script (`Tibt`, `39`). */
    public const val TIBETAN: Int = 39

    /** Unified Canadian Aboriginal Syllabics script (`Cans`, `40`). */
    public const val CANADIAN_ABORIGINAL: Int = 40

    /** Yi script (`Yiii`, `41`). */
    public const val YI: Int = 41

    /** Braille script (`Brai`, `46`). */
    public const val BRAILLE: Int = 46

    /** Katakana or Hiragana script (`Hrkt`, `54`). */
    public const val KATAKANA_OR_HIRAGANA: Int = 54

    /** Unassigned / unknown script (`Zzzz`, `103`). */
    public const val UNKNOWN: Int = 103

    /** Japanese script combining Han, Hiragana, and Katakana (`Jpan`, `105`). */
    public const val JAPANESE: Int = 105

    /** Korean script combining Hangul and Han (`Kore`, `119`). */
    public const val KOREAN: Int = 119

    /** Exclusive upper bound on valid script codes (`208`). */
    public const val CODE_LIMIT: Int = SegmentationData.SCRIPT_CODE_LIMIT

    private val nameLookup: Map<String, Int> by lazy {
        val map = HashMap<String, Int>(CODE_LIMIT * 3)
        for (code in 0 until CODE_LIMIT) {
            val full = SegmentationData.SCRIPT_NAMES[code]
            val short = SegmentationData.SCRIPT_SHORT_NAMES[code]
            if (full.isNotEmpty() && full != "InvalidCode") {
                map[normalizeKey(full)] = code
            }
            if (short.isNotEmpty() && short != "InvalidCode") {
                map[normalizeKey(short)] = code
            }
        }
        map
    }

    /** Returns the Unicode 16.0.0 script code for [codePoint]. */
    public fun getScript(codePoint: Int): Int {
        require(codePoint in 0..0x10FFFF) { "Code point out of range: $codePoint" }
        return SegmentationData.getScript(codePoint)
    }

    /** Returns `true` if [codePoint] uses [script] (via `Script` or `Script_Extensions`). */
    public fun hasScript(codePoint: Int, script: Int): Boolean {
        if (codePoint !in 0..0x10FFFF) return false
        return SegmentationData.hasScript(codePoint, script)
    }

    /** Returns the long Unicode property name for [scriptCode], or `"InvalidCode"`. */
    public fun getName(scriptCode: Int): String =
        if (scriptCode in 0 until CODE_LIMIT) SegmentationData.SCRIPT_NAMES[scriptCode] else "InvalidCode"

    /** Returns the 4-letter ISO 15924 short name for [scriptCode], or `"InvalidCode"`. */
    public fun getShortName(scriptCode: Int): String =
        if (scriptCode in 0 until CODE_LIMIT) SegmentationData.SCRIPT_SHORT_NAMES[scriptCode] else "InvalidCode"

    /**
     * Resolves a full script name or 4-letter ISO 15924 code (case-insensitive, ignoring underscores,
     * spaces, and hyphens), returning [INVALID_CODE] if unrecognized.
     */
    public fun getCodeFromName(nameOrAbbr: String): Int =
        nameLookup[normalizeKey(nameOrAbbr)] ?: INVALID_CODE

    private fun normalizeKey(value: String): String =
        buildString(value.length) {
            for (ch in value) {
                if (ch != '_' && ch != '-' && ch != ' ') {
                    append(ch.lowercaseChar())
                }
            }
        }
}
