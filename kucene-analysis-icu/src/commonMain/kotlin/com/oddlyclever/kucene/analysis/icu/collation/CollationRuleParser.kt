package com.oddlyclever.kucene.analysis.icu.collation

import com.oddlyclever.kucene.analysis.icu.Normalizer2
import com.oddlyclever.kucene.analysis.icu.UnicodeSet
import com.oddlyclever.kucene.analysis.icu.tokenattributes.UScript

/** Thrown for invalid collation rule text, like `java.text.ParseException` from ICU's rule parser. */
public class CollationRuleParseException(message: String, public val errorOffset: Int, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

/** Parses ICU collation rule text, ported from ICU4J 77.1's `CollationRuleParser`. */
internal class CollationRuleParser(private val baseData: CollationData) {
    /** Receives resets, relations and set options as they are parsed. */
    abstract class Sink {
        abstract fun addReset(strength: Int, str: CharSequence)

        abstract fun addRelation(strength: Int, prefix: CharSequence, str: CharSequence, extension: CharSequence)

        open fun suppressContractions(set: UnicodeSet) {}

        open fun optimize(set: UnicodeSet) {}
    }

    /** Provides the rules `[import langTag]` names. */
    fun interface Importer {
        fun getRules(localeID: String, collationType: String): String
    }

    private var rules = ""
    private lateinit var settings: CollationSettings
    private var sink: Sink? = null
    private var importer: Importer? = null
    private var ruleIndex = 0
    private val rawBuilder = StringBuilder()

    fun setSink(s: Sink) {
        sink = s
    }

    fun setImporter(i: Importer?) {
        importer = i
    }

    fun parse(ruleString: String, outSettings: CollationSettings) {
        settings = outSettings
        parse(ruleString)
    }

    private fun parse(ruleString: String) {
        rules = ruleString
        ruleIndex = 0
        while (ruleIndex < rules.length) {
            val c = rules[ruleIndex]
            if (isWhiteSpace(c)) {
                ++ruleIndex
                continue
            }
            when (c.code) {
                0x26 -> parseRuleChain()
                0x5b -> parseSetting()
                0x23 -> ruleIndex = skipComment(ruleIndex + 1)
                0x40 -> {
                    settings.setFlag(CollationSettings.BACKWARD_SECONDARY, true)
                    ++ruleIndex
                }
                0x21 -> ++ruleIndex
                else -> setParseError("expected a reset or setting or comment")
            }
        }
    }

    private fun parseRuleChain() {
        val resetStrength = parseResetAndPosition()
        var isFirstRelation = true
        while (true) {
            val result = parseRelationOperator()
            if (result < 0) {
                if (ruleIndex < rules.length && rules[ruleIndex].code == 0x23) {
                    ruleIndex = skipComment(ruleIndex + 1)
                    continue
                }
                if (isFirstRelation) setParseError("reset not followed by a relation")
                return
            }
            val strength = result and STRENGTH_MASK
            if (resetStrength < Collator.IDENTICAL) {
                if (isFirstRelation) {
                    if (strength != resetStrength) setParseError("reset-before strength differs from its first relation")
                } else if (strength < resetStrength) {
                    setParseError("reset-before strength followed by a stronger relation")
                }
            }
            val i = ruleIndex + (result shr OFFSET_SHIFT)
            if ((result and STARRED_FLAG) == 0) parseRelationStrings(strength, i) else parseStarredCharacters(strength, i)
            isFirstRelation = false
        }
    }

    private fun parseResetAndPosition(): Int {
        var i = skipWhiteSpace(ruleIndex + 1)
        var j = i + BEFORE.length
        val resetStrength: Int
        if (rules.regionMatches(i, BEFORE, 0, BEFORE.length) && j < rules.length && isWhiteSpace(rules[j]) &&
            skipWhiteSpace(j + 1).also { j = it } + 1 < rules.length && rules[j].code in 0x31..0x33 && rules[j + 1].code == 0x5d
        ) {
            resetStrength = Collator.PRIMARY + (rules[j].code - 0x31)
            i = skipWhiteSpace(j + 2)
        } else {
            resetStrength = Collator.IDENTICAL
        }
        if (i >= rules.length) setParseError("reset without position")
        i = if (rules[i].code == 0x5b) parseSpecialPosition(i, rawBuilder) else parseTailoringString(i, rawBuilder)
        try {
            sink!!.addReset(resetStrength, rawBuilder)
        } catch (e: CollationRuleParseException) {
            throw e
        } catch (e: Exception) {
            setParseError("adding reset failed", e)
        }
        ruleIndex = i
        return resetStrength
    }

    private fun parseRelationOperator(): Int {
        ruleIndex = skipWhiteSpace(ruleIndex)
        if (ruleIndex >= rules.length) return UCOL_DEFAULT
        var strength: Int
        var i = ruleIndex
        when (rules[i++].code) {
            0x3c -> {
                if (i < rules.length && rules[i].code == 0x3c) {
                    ++i
                    if (i < rules.length && rules[i].code == 0x3c) {
                        ++i
                        if (i < rules.length && rules[i].code == 0x3c) {
                            ++i
                            strength = Collator.QUATERNARY
                        } else {
                            strength = Collator.TERTIARY
                        }
                    } else {
                        strength = Collator.SECONDARY
                    }
                } else {
                    strength = Collator.PRIMARY
                }
                if (i < rules.length && rules[i].code == 0x2a) {
                    ++i
                    strength = strength or STARRED_FLAG
                }
            }
            0x3b -> strength = Collator.SECONDARY
            0x2c -> strength = Collator.TERTIARY
            0x3d -> {
                strength = Collator.IDENTICAL
                if (i < rules.length && rules[i].code == 0x2a) {
                    ++i
                    strength = strength or STARRED_FLAG
                }
            }
            else -> return UCOL_DEFAULT
        }
        return ((i - ruleIndex) shl OFFSET_SHIFT) or strength
    }

    private fun parseRelationStrings(strength: Int, iIn: Int) {
        var prefix = ""
        var extension: CharSequence = ""
        var i = parseTailoringString(iIn, rawBuilder)
        var next = if (i < rules.length) rules[i].code else 0
        if (next == 0x7c) {
            prefix = rawBuilder.toString()
            i = parseTailoringString(i + 1, rawBuilder)
            next = if (i < rules.length) rules[i].code else 0
        }
        if (next == 0x2f) {
            val extBuilder = StringBuilder()
            i = parseTailoringString(i + 1, extBuilder)
            extension = extBuilder
        }
        if (prefix.isNotEmpty()) {
            val prefix0 = Normalizer2.codePointAt(prefix, 0)
            val c = Normalizer2.codePointAt(rawBuilder, 0)
            if (!Normalizer2.NFC.hasBoundaryBefore(prefix0) || !Normalizer2.NFC.hasBoundaryBefore(c)) {
                setParseError("in 'prefix|str', prefix and str must each start with an NFC boundary")
            }
        }
        try {
            sink!!.addRelation(strength, prefix, rawBuilder, extension)
        } catch (e: CollationRuleParseException) {
            throw e
        } catch (e: Exception) {
            setParseError("adding relation failed", e)
        }
        ruleIndex = i
    }

    private fun isNfdInert(c: Int): Boolean = CollationNorm.combiningClass(c) == 0 && CollationNorm.decomposition(c) == null

    private fun addSingle(strength: Int, c: Int) {
        try {
            sink!!.addRelation(strength, "", StringBuilder().also { Normalizer2.appendCodePoint(it, c) }, "")
        } catch (e: CollationRuleParseException) {
            throw e
        } catch (e: Exception) {
            setParseError("adding relation failed", e)
        }
    }

    private fun parseStarredCharacters(strength: Int, iIn: Int) {
        var i = parseString(skipWhiteSpace(iIn), rawBuilder)
        if (rawBuilder.isEmpty()) setParseError("missing starred-relation string")
        var prev = -1
        var j = 0
        while (true) {
            while (j < rawBuilder.length) {
                val c = Normalizer2.codePointAt(rawBuilder, j)
                if (!isNfdInert(c)) setParseError("starred-relation string is not all NFD-inert")
                addSingle(strength, c)
                j += Normalizer2.charCount(c)
                prev = c
            }
            if (i >= rules.length || rules[i].code != 0x2d) break
            if (prev < 0) setParseError("range without start in starred-relation string")
            i = parseString(i + 1, rawBuilder)
            if (rawBuilder.isEmpty()) setParseError("range without end in starred-relation string")
            val c = Normalizer2.codePointAt(rawBuilder, 0)
            if (c < prev) setParseError("range start greater than end in starred-relation string")
            while (++prev <= c) {
                if (!isNfdInert(prev)) setParseError("starred-relation string range is not all NFD-inert")
                if (isSurrogate(prev)) setParseError("starred-relation string range contains a surrogate")
                if (prev in 0xfffd..0xffff) setParseError("starred-relation string range contains U+FFFD, U+FFFE or U+FFFF")
                addSingle(strength, prev)
            }
            prev = -1
            j = Normalizer2.charCount(c)
        }
        ruleIndex = skipWhiteSpace(i)
    }

    private fun parseTailoringString(iIn: Int, raw: StringBuilder): Int {
        val i = parseString(skipWhiteSpace(iIn), raw)
        if (raw.isEmpty()) setParseError("missing relation string")
        return skipWhiteSpace(i)
    }

    private fun parseString(iIn: Int, raw: StringBuilder): Int {
        var i = iIn
        raw.setLength(0)
        while (i < rules.length) {
            var c = rules[i++]
            if (isSyntaxChar(c.code)) {
                if (c.code == 0x27) {
                    if (i < rules.length && rules[i].code == 0x27) {
                        raw.append('\'')
                        ++i
                        continue
                    }
                    while (true) {
                        if (i == rules.length) setParseError("quoted literal text missing terminating apostrophe")
                        c = rules[i++]
                        if (c.code == 0x27) {
                            if (i < rules.length && rules[i].code == 0x27) ++i else break
                        }
                        raw.append(c)
                    }
                } else if (c.code == 0x5c) {
                    if (i == rules.length) setParseError("backslash escape at the end of the rule string")
                    val cp = Normalizer2.codePointAt(rules, i)
                    Normalizer2.appendCodePoint(raw, cp)
                    i += Normalizer2.charCount(cp)
                } else {
                    --i
                    break
                }
            } else if (isWhiteSpace(c)) {
                --i
                break
            } else {
                raw.append(c)
            }
        }
        var j = 0
        while (j < raw.length) {
            val c = Normalizer2.codePointAt(raw, j)
            if (isSurrogate(c)) setParseError("string contains an unpaired surrogate")
            if (c in 0xfffd..0xffff) setParseError("string contains U+FFFD, U+FFFE or U+FFFF")
            j += Normalizer2.charCount(c)
        }
        return i
    }

    private fun parseSpecialPosition(i: Int, str: StringBuilder): Int {
        var j = readWords(i + 1, rawBuilder)
        if (j > i && rules[j].code == 0x5d && rawBuilder.isNotEmpty()) {
            ++j
            val raw = rawBuilder.toString()
            str.setLength(0)
            val pos = POSITION_NAMES.indexOf(raw)
            if (pos >= 0) {
                str.append(POS_LEAD).append((POS_BASE + pos).toChar())
                return j
            }
            if (raw == "top") {
                str.append(POS_LEAD).append((POS_BASE + LAST_REGULAR).toChar())
                return j
            }
            if (raw == "variable top") {
                str.append(POS_LEAD).append((POS_BASE + LAST_VARIABLE).toChar())
                return j
            }
        }
        setParseError("not a valid special reset position")
    }

    private fun parseSetting() {
        val i = ruleIndex + 1
        var j = readWords(i, rawBuilder)
        if (j <= i || rawBuilder.isEmpty()) setParseError("expected a setting/option at '['")
        var raw = rawBuilder.toString()
        if (rules[j].code == 0x5d) {
            ++j
            if (raw.startsWith("reorder") && (raw.length == 7 || raw[7] == ' ')) {
                parseReordering(raw)
                ruleIndex = j
                return
            }
            if (raw == "backwards 2") {
                settings.setFlag(CollationSettings.BACKWARD_SECONDARY, true)
                ruleIndex = j
                return
            }
            val v: String
            val valueIndex = raw.lastIndexOf(' ')
            if (valueIndex >= 0) {
                v = raw.substring(valueIndex + 1)
                raw = raw.substring(0, valueIndex)
            } else {
                v = ""
            }
            when (raw) {
                "strength" -> if (v.length == 1) {
                    val c = v[0].code
                    val value = when {
                        c in 0x31..0x34 -> Collator.PRIMARY + (c - 0x31)
                        c == 0x49 -> Collator.IDENTICAL
                        else -> UCOL_DEFAULT
                    }
                    if (value != UCOL_DEFAULT) {
                        settings.setStrength(value)
                        ruleIndex = j
                        return
                    }
                }
                "alternate" -> {
                    val value = when (v) {
                        "non-ignorable" -> 0
                        "shifted" -> 1
                        else -> UCOL_DEFAULT
                    }
                    if (value != UCOL_DEFAULT) {
                        settings.setAlternateHandlingShifted(value > 0)
                        ruleIndex = j
                        return
                    }
                }
                "maxVariable" -> {
                    val value = when (v) {
                        "space" -> CollationSettings.MAX_VAR_SPACE
                        "punct" -> CollationSettings.MAX_VAR_PUNCT
                        "symbol" -> CollationSettings.MAX_VAR_SYMBOL
                        "currency" -> CollationSettings.MAX_VAR_CURRENCY
                        else -> UCOL_DEFAULT
                    }
                    if (value != UCOL_DEFAULT) {
                        settings.setMaxVariable(value, 0)
                        settings.variableTop = baseData.getLastPrimaryForGroup(ReorderCodes.FIRST + value)
                        ruleIndex = j
                        return
                    }
                }
                "caseFirst" -> {
                    val value = when (v) {
                        "off" -> UCOL_OFF
                        "lower" -> CollationSettings.CASE_FIRST
                        "upper" -> CollationSettings.CASE_FIRST_AND_UPPER_MASK
                        else -> UCOL_DEFAULT
                    }
                    if (value != UCOL_DEFAULT) {
                        settings.setCaseFirst(value)
                        ruleIndex = j
                        return
                    }
                }
                "caseLevel", "normalization", "numericOrdering" -> {
                    val value = getOnOffValue(v)
                    if (value != UCOL_DEFAULT) {
                        val flag = when (raw) {
                            "caseLevel" -> CollationSettings.CASE_LEVEL
                            "normalization" -> CollationSettings.CHECK_FCD
                            else -> CollationSettings.NUMERIC
                        }
                        settings.setFlag(flag, value > 0)
                        ruleIndex = j
                        return
                    }
                }
                "hiraganaQ" -> {
                    val value = getOnOffValue(v)
                    if (value != UCOL_DEFAULT) {
                        if (value == UCOL_ON) setParseError("[hiraganaQ on] is not supported")
                        ruleIndex = j
                        return
                    }
                }
                "import" -> {
                    val (baseID, collationType) = try {
                        parseLanguageTag(v)
                    } catch (e: Exception) {
                        setParseError("expected language tag in [import langTag]", e)
                    }
                    val imp = importer ?: setParseError("[import langTag] is not supported")
                    val importedRules = try {
                        imp.getRules(baseID, collationType ?: "standard")
                    } catch (e: Exception) {
                        setParseError("[import langTag] failed", e)
                    }
                    val outerRules = rules
                    val outerRuleIndex = ruleIndex
                    try {
                        parse(importedRules)
                    } catch (e: Exception) {
                        ruleIndex = outerRuleIndex
                        setParseError("parsing imported rules failed", e)
                    }
                    rules = outerRules
                    ruleIndex = j
                    return
                }
            }
        } else if (rules[j].code == 0x5b) {
            val set: UnicodeSet
            val result = parseUnicodeSet(j)
            set = result.first
            j = result.second
            if (raw == "optimize") {
                try {
                    sink!!.optimize(set)
                } catch (e: Exception) {
                    setParseError("[optimize set] failed", e)
                }
                ruleIndex = j
                return
            } else if (raw == "suppressContractions") {
                try {
                    sink!!.suppressContractions(set)
                } catch (e: Exception) {
                    setParseError("[suppressContractions set] failed", e)
                }
                ruleIndex = j
                return
            }
        }
        setParseError("not a valid setting/option")
    }

    private fun parseReordering(raw: CharSequence) {
        var i = 7
        if (i == raw.length) {
            settings.resetReordering()
            return
        }
        val reorderCodes = ArrayList<Int>()
        while (i < raw.length) {
            ++i
            var limit = i
            while (limit < raw.length && raw[limit] != ' ') ++limit
            val word = raw.subSequence(i, limit).toString()
            val code = getReorderCode(word)
            if (code < 0) setParseError("unknown script or reorder code")
            reorderCodes += code
            i = limit
        }
        if (reorderCodes.isEmpty()) settings.resetReordering() else settings.setReordering(baseData, reorderCodes.toIntArray())
    }

    private fun parseUnicodeSet(i: Int): Pair<UnicodeSet, Int> {
        var level = 0
        var j = i
        while (true) {
            if (j == rules.length) setParseError("unbalanced UnicodeSet pattern brackets")
            val c = rules[j++].code
            if (c == 0x5b) {
                ++level
            } else if (c == 0x5d) {
                if (--level == 0) break
            }
        }
        val set = try {
            UnicodeSet.parse(rules.substring(i, j))
        } catch (e: Exception) {
            setParseError("not a valid UnicodeSet pattern: " + e.message)
        }
        j = skipWhiteSpace(j)
        if (j == rules.length || rules[j].code != 0x5d) setParseError("missing option-terminating ']' after UnicodeSet pattern")
        return set to j + 1
    }

    private fun readWords(iIn: Int, raw: StringBuilder): Int {
        raw.setLength(0)
        var i = skipWhiteSpace(iIn)
        while (true) {
            if (i >= rules.length) return 0
            val c = rules[i]
            if (isSyntaxChar(c.code) && c.code != 0x2d && c.code != 0x5f) {
                if (raw.isEmpty()) return i
                val lastIndex = raw.length - 1
                if (raw[lastIndex] == ' ') raw.setLength(lastIndex)
                return i
            }
            if (isWhiteSpace(c)) {
                raw.append(' ')
                i = skipWhiteSpace(i + 1)
            } else {
                raw.append(c)
                ++i
            }
        }
    }

    private fun skipComment(iIn: Int): Int {
        var i = iIn
        while (i < rules.length) {
            val c = rules[i++].code
            if (c == 0xa || c == 0xc || c == 0xd || c == 0x85 || c == 0x2028 || c == 0x2029) break
        }
        return i
    }

    private fun setParseError(reason: String, e: Exception? = null): Nothing {
        val msg = StringBuilder(if (e == null) reason else reason + ": " + e.message)
        msg.append(" at index ").append(ruleIndex).append(" near \"")
        var start = ruleIndex - (U_PARSE_CONTEXT_LEN - 1)
        if (start < 0) {
            start = 0
        } else if (start > 0 && rules[start].isLowSurrogate()) {
            ++start
        }
        msg.append(rules, start, ruleIndex).append('!')
        var length = rules.length - ruleIndex
        if (length >= U_PARSE_CONTEXT_LEN) {
            length = U_PARSE_CONTEXT_LEN - 1
            if (rules[ruleIndex + length - 1].isHighSurrogate()) --length
        }
        msg.append(rules, ruleIndex, ruleIndex + length).append('"')
        throw CollationRuleParseException(msg.toString(), ruleIndex, e)
    }

    private fun skipWhiteSpace(iIn: Int): Int {
        var i = iIn
        while (i < rules.length && isWhiteSpace(rules[i])) ++i
        return i
    }

    companion object {
        // Special reset positions; each is stored in a tailoring string as POS_LEAD, POS_BASE + position.
        const val FIRST_TERTIARY_IGNORABLE = 0
        const val LAST_TERTIARY_IGNORABLE = 1
        const val FIRST_SECONDARY_IGNORABLE = 2
        const val LAST_SECONDARY_IGNORABLE = 3
        const val FIRST_PRIMARY_IGNORABLE = 4
        const val LAST_PRIMARY_IGNORABLE = 5
        const val FIRST_VARIABLE = 6
        const val LAST_VARIABLE = 7
        const val FIRST_REGULAR = 8
        const val LAST_REGULAR = 9
        const val FIRST_IMPLICIT = 10
        const val LAST_IMPLICIT = 11
        const val FIRST_TRAILING = 12
        const val LAST_TRAILING = 13

        const val POS_LEAD = '￾'
        const val POS_BASE = 0x2800

        private val POSITION_NAMES = listOf(
            "first tertiary ignorable", "last tertiary ignorable", "first secondary ignorable", "last secondary ignorable",
            "first primary ignorable", "last primary ignorable", "first variable", "last variable", "first regular",
            "last regular", "first implicit", "last implicit", "first trailing", "last trailing",
        )

        private const val UCOL_DEFAULT = -1
        private const val UCOL_OFF = 0
        private const val UCOL_ON = 1
        private const val STRENGTH_MASK = 0xf
        private const val STARRED_FLAG = 0x10
        private const val OFFSET_SHIFT = 8
        private const val BEFORE = "[before"
        private const val U_PARSE_CONTEXT_LEN = 16
        private val SPECIAL_REORDER_CODES = listOf("space", "punct", "symbol", "currency", "digit")

        fun getReorderCode(word: String): Int {
            for (i in SPECIAL_REORDER_CODES.indices) if (word.equals(SPECIAL_REORDER_CODES[i], ignoreCase = true)) return ReorderCodes.FIRST + i
            val script = UScript.getCodeFromName(word)
            if (script >= 0) return script
            if (word.equals("others", ignoreCase = true)) return ReorderCodes.OTHERS
            return -1
        }

        private fun getOnOffValue(s: String): Int = when (s) {
            "on" -> UCOL_ON
            "off" -> UCOL_OFF
            else -> UCOL_DEFAULT
        }

        private fun isSurrogate(c: Int): Boolean = (c and 0xfffff800.toInt()) == 0xd800

        private fun isSyntaxChar(c: Int): Boolean =
            c in 0x21..0x7e && (c <= 0x2f || c in 0x3a..0x40 || c in 0x5b..0x60 || c >= 0x7b)

        /** ICU's `PatternProps.isWhiteSpace`. */
        fun isWhiteSpace(c: Char): Boolean {
            val x = c.code
            return x in 0x09..0x0d || x == 0x20 || x == 0x85 || x == 0x200e || x == 0x200f || x == 0x2028 || x == 0x2029
        }

        private val LEGACY_COLLATION_TYPES = mapOf(
            "dict" to "dictionary", "gb2312" to "gb2312han", "phonebk" to "phonebook", "trad" to "traditional",
        )

        /**
         * The ICU base name and `collation` keyword of a BCP 47 tag, as `ULocale.forLanguageTag(tag).getBaseName()` and
         * `getKeywordValue("collation")` give them: `de-u-co-phonebk` is `de` and `phonebook`.
         */
        fun parseLanguageTag(tag: String): Pair<String, String?> {
            val parts = tag.replace('_', '-').split('-')
            require(parts.isNotEmpty() && parts[0].isNotEmpty() && parts[0].all { it.isLetter() } && parts[0].length in 2..8) { "Invalid language tag: $tag" }
            val base = ArrayList<String>()
            var i = 0
            val language = parts[i++].lowercase()
            base += if (language == "und" || language == "root") "" else language
            if (i < parts.size && parts[i].length == 4 && parts[i].all { it.isLetter() }) {
                base += parts[i++].lowercase().replaceFirstChar { it.uppercaseChar() }
            }
            if (i < parts.size && ((parts[i].length == 2 && parts[i].all { it.isLetter() }) || (parts[i].length == 3 && parts[i].all { it.isDigit() }))) {
                base += parts[i++].uppercase()
            }
            var collation: String? = null
            while (i < parts.size) {
                if (parts[i].equals("u", ignoreCase = true)) {
                    ++i
                    while (i < parts.size && parts[i].length > 1) {
                        val key = parts[i++].lowercase()
                        val values = ArrayList<String>()
                        while (i < parts.size && parts[i].length > 2) values += parts[i++].lowercase()
                        if (key == "co" && values.isNotEmpty()) {
                            val v = values.joinToString("-")
                            collation = LEGACY_COLLATION_TYPES[v] ?: v
                        }
                    }
                } else {
                    ++i
                }
            }
            return base.joinToString("_").trimStart('_') to collation
        }
    }
}
