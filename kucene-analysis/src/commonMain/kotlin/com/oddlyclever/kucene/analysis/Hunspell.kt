package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.isLetterCodePoint
import com.oddlyclever.kucene.lowercaseLikeLucene

/**
 * Pure-Kotlin Multiplatform Hunspell `.aff` and `.dic` dictionary matching Apache Lucene's
 * `org.apache.lucene.analysis.hunspell.Dictionary`.
 *
 * Parses `FLAG` modes (`UTF-8`, single-byte/char, `long`, `num`), `AF`/`AM` alias tables,
 * `PFX`/`SFX` rules (with cross-product, continuation flags, and regex-like conditions),
 * `ICONV`/`OCONV` conversions, `IGNORE`, `NEEDAFFIX`, `CIRCUMFIX`, `ONLYINCOMPOUND`, `KEEPCASE`,
 * `FULLSTRIP`, `COMPLEXPREFIXES`, `CHECKSHARPS`, and morphological `st:` stem exceptions.
 */
public class HunspellDictionary private constructor(
    public val ignoreCase: Boolean,
    public val fullStrip: Boolean,
    public val complexPrefixes: Boolean,
    public val checkSharpS: Boolean,
    internal val needAffix: Int,
    internal val circumfix: Int,
    internal val onlyInCompound: Int,
    internal val keepCase: Int,
    internal val forbiddenWord: Int,
    internal val noSuggest: Int,
    internal val subStandard: Int,
    internal val forceUCase: Int,
    internal val compoundFlag: Int,
    internal val compoundBegin: Int,
    internal val compoundMiddle: Int,
    internal val compoundEnd: Int,
    internal val compoundPermit: Int,
    internal val compoundForbid: Int,
    internal val compoundMin: Int,
    internal val compoundMax: Int,
    internal val checkCompoundDup: Boolean,
    internal val checkCompoundCase: Boolean,
    internal val checkCompoundRep: Boolean,
    internal val checkCompoundTriple: Boolean,
    internal val simplifiedTriple: Boolean,
    internal val enableSplitSuggestions: Boolean,
    internal val maxNGramSuggestions: Int,
    internal val maxDiff: Int,
    internal val onlyMaxDiff: Boolean,
    internal val language: String?,
    internal val tryChars: String,
    internal val neighborKeyGroups: List<String>,
    internal val repTable: List<HunspellRepEntry>,
    internal val mapTable: List<List<String>>,
    internal val breaks: HunspellBreaks,
    internal val compoundRules: List<HunspellCompoundRule>,
    internal val checkCompoundPatterns: List<HunspellCheckCompoundPattern>,
    internal val flagMode: FlagMode,
    private val aliases: List<String>,
    private val ignoreChars: Set<Char>,
    private val iconv: List<Pair<String, String>>,
    internal val oconv: List<Pair<String, String>>,
    internal val entries: Map<String, List<DictEntry>>,
    internal val prefixesByAppend: Map<String, List<AffixRule>>,
    internal val suffixesByAppend: Map<String, List<AffixRule>>,
    private val maxPrefixLen: Int,
    private val maxSuffixLen: Int,
    private val secondStagePrefixFlags: Set<Int>,
    private val secondStageSuffixFlags: Set<Int>,
) {
    internal data class DictEntry(
        val flags: Set<Int>,
        val stemException: String?,
        val morphData: String = "",
        val originalWord: String = "",
    )

    internal class HunspellRepEntry(rawPattern: String, rawReplacement: String) {
        private val mustStart: Boolean = rawPattern.startsWith("^")
        private val mustEnd: Boolean = rawPattern.endsWith("$")
        private val pattern: String = rawPattern.substring(
            if (mustStart) 1 else 0,
            rawPattern.length - (if (mustEnd) 1 else 0),
        )
        private val replacement: String = rawReplacement.replace('_', ' ')
        private val patternLen: Int = pattern.length

        fun isMiddle(): Boolean = !mustStart && !mustEnd

        fun substitute(word: String): List<String> {
            if (mustStart) {
                val matches = if (mustEnd) word == pattern else word.startsWith(pattern)
                return if (matches) {
                    listOf(replacement + word.substring(patternLen))
                } else {
                    emptyList()
                }
            }
            if (mustEnd) {
                return if (word.endsWith(pattern)) {
                    listOf(word.substring(0, word.length - patternLen) + replacement)
                } else {
                    emptyList()
                }
            }
            var pos = word.indexOf(pattern)
            if (pos < 0) return emptyList()
            val result = ArrayList<String>()
            while (pos >= 0) {
                result.add(word.substring(0, pos) + replacement + word.substring(pos + patternLen))
                pos = word.indexOf(pattern, pos + 1)
            }
            return result
        }
    }

    internal class HunspellBreaks(
        val starting: List<String>,
        val ending: List<String>,
        val middle: List<String>,
    ) {
        val isNotEmpty: Boolean
            get() = middle.isNotEmpty() || starting.isNotEmpty() || ending.isNotEmpty()

        companion object {
            val DEFAULT: HunspellBreaks = HunspellBreaks(listOf("-"), listOf("-"), listOf("-"))
        }
    }

    internal class HunspellCompoundRule(
        private val items: List<RuleItem>,
    ) {
        internal data class RuleItem(val flag: Int, val quantifier: Char)

        fun mayMatch(words: List<Set<Int>>): Boolean = match(words, 0, 0, fully = false)

        fun fullyMatches(words: List<Set<Int>>): Boolean = match(words, 0, 0, fully = true)

        private fun match(
            words: List<Set<Int>>,
            patternIndex: Int,
            wordIndexIn: Int,
            fully: Boolean,
        ): Boolean {
            if (patternIndex >= items.size) {
                return wordIndexIn >= words.size
            }
            if (wordIndexIn >= words.size && !fully) {
                return true
            }
            val item = items[patternIndex]
            var wordIndex = wordIndexIn
            if (item.quantifier == '*') {
                val startWi = wordIndex
                while (wordIndex < words.size && item.flag in words[wordIndex]) {
                    wordIndex++
                }
                while (wordIndex >= startWi) {
                    if (match(words, patternIndex + 1, wordIndex, fully)) {
                        return true
                    }
                    wordIndex--
                }
                return false
            }
            val currentMatches = wordIndex < words.size && item.flag in words[wordIndex]
            if (item.quantifier == '?') {
                if (currentMatches && match(words, patternIndex + 1, wordIndex + 1, fully)) {
                    return true
                }
                return match(words, patternIndex + 1, wordIndex, fully)
            }
            return currentMatches && match(words, patternIndex + 1, wordIndex + 1, fully)
        }
    }

    internal class HunspellCheckCompoundPattern(
        private val endChars: String,
        private val beginChars: String,
        private val endFlags: Set<Int>,
        private val beginFlags: Set<Int>,
        val replacement: String?,
    ) {
        fun prohibitsCompounding(
            word: String,
            breakPos: Int,
            rootBeforeWord: String,
            rootBeforeFlags: Set<Int>,
            rootAfterWord: String,
            rootAfterFlags: Set<Int>,
        ): Boolean {
            if (endChars == "0") {
                if (!charsMatch(word, breakPos - rootBeforeWord.length, rootBeforeWord)) return false
            } else if (!charsMatch(word, breakPos - endChars.length, endChars)) {
                return false
            }
            if (beginChars == "0") {
                if (!charsMatch(word, breakPos, rootAfterWord)) return false
            } else if (!charsMatch(word, breakPos, beginChars)) {
                return false
            }
            if (endFlags.isNotEmpty() && !rootBeforeFlags.containsAll(endFlags)) return false
            if (beginFlags.isNotEmpty() && !rootAfterFlags.containsAll(beginFlags)) return false
            return true
        }

        fun expandReplacement(word: String, breakPos: Int): String? {
            if (replacement != null && charsMatch(word, breakPos, replacement)) {
                return word.substring(0, breakPos) +
                    endChars +
                    beginChars +
                    word.substring(breakPos + replacement.length)
            }
            return null
        }

        fun endLength(): Int = endChars.length

        private fun charsMatch(word: String, offset: Int, pattern: String): Boolean {
            if (offset < 0 || offset > word.length || word.length - offset < pattern.length) {
                return false
            }
            return word.startsWith(pattern, offset)
        }
    }

    internal class AffixRule(
        val flag: Int,
        val append: String,
        val strip: String,
        val crossProduct: Boolean,
        val contFlags: Set<Int>,
        private val condition: AffixCondition?,
        val flagRaw: String = "",
    ) {
        fun hasFlag(f: Int): Boolean = f != NO_FLAG && f in contFlags

        fun acceptsPrefixStem(stem: String): Boolean =
            condition == null || condition.matchesPrefix(stem)

        fun acceptsSuffixStem(stem: String): Boolean =
            condition == null || condition.matchesSuffix(stem)
    }

    internal class AffixCondition(
        private val atoms: List<Atom>,
    ) {
        sealed interface Atom {
            fun matches(c: Char): Boolean
            data object AnyChar : Atom {
                override fun matches(c: Char): Boolean = true
            }
            class Exact(private val expected: Char) : Atom {
                override fun matches(c: Char): Boolean = c == expected
            }
            class CharSet(private val chars: Set<Char>, private val negated: Boolean) : Atom {
                override fun matches(c: Char): Boolean = if (negated) c !in chars else c in chars
            }
        }

        val length: Int get() = atoms.size

        fun matchesPrefix(stem: String): Boolean {
            if (stem.length < atoms.size) return false
            for (i in atoms.indices) {
                if (!atoms[i].matches(stem[i])) return false
            }
            return true
        }

        fun matchesSuffix(stem: String): Boolean {
            val offset = stem.length - atoms.size
            if (offset < 0) return false
            for (i in atoms.indices) {
                if (!atoms[i].matches(stem[offset + i])) return false
            }
            return true
        }

        companion object {
            fun parse(raw: String, foldCase: Boolean): AffixCondition? {
                if (raw.isEmpty() || raw == ".") return null
                val text = if (foldCase) lowercaseLikeLucene(raw) else raw
                val atoms = ArrayList<Atom>()
                var i = 0
                while (i < text.length) {
                    when (val ch = text[i]) {
                        '.' -> {
                            atoms.add(Atom.AnyChar)
                            i++
                        }
                        '[' -> {
                            val close = text.indexOf(']', i + 1)
                            if (close < 0) {
                                atoms.add(Atom.Exact(ch))
                                i++
                            } else {
                                var start = i + 1
                                var negated = false
                                if (start < close && text[start] == '^') {
                                    negated = true
                                    start++
                                }
                                val set = HashSet<Char>()
                                for (k in start until close) {
                                    set.add(text[k])
                                }
                                atoms.add(Atom.CharSet(set, negated))
                                i = close + 1
                            }
                        }
                        else -> {
                            atoms.add(Atom.Exact(ch))
                            i++
                        }
                    }
                }
                return if (atoms.isEmpty()) null else AffixCondition(atoms)
            }
        }
    }

    internal enum class FlagMode {
        CHAR,
        LONG,
        NUM,
    }

    internal fun mayNeedInputCleaning(): Boolean = iconv.isNotEmpty() || ignoreChars.isNotEmpty()

    internal fun cleanInput(word: String): String {
        val step1 = if (iconv.isNotEmpty()) applyConversions(word, iconv) else word
        if (ignoreChars.isEmpty()) return step1
        val sb = StringBuilder(step1.length)
        for (ch in step1) {
            if (ch !in ignoreChars) sb.append(ch)
        }
        return sb.toString()
    }

    internal fun applyOutputConversion(stem: String): String =
        if (oconv.isEmpty()) stem else applyConversions(stem, oconv)

    private fun applyConversions(input: String, mappings: List<Pair<String, String>>): String {
        if (input.isEmpty()) return input
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            var matchedFrom: String? = null
            var matchedTo: String? = null
            for ((from, to) in mappings) {
                if (from.isNotEmpty() &&
                    input.startsWith(from, i) &&
                    (matchedFrom == null || from.length > matchedFrom.length)
                ) {
                    matchedFrom = from
                    matchedTo = to
                }
            }
            if (matchedFrom != null) {
                sb.append(matchedTo!!)
                i += matchedFrom.length
            } else {
                sb.append(input[i])
                i++
            }
        }
        return sb.toString()
    }

    internal fun lookupWord(word: String): List<DictEntry>? {
        val key = if (ignoreCase) lowercaseLikeLucene(word) else word
        return entries[key]
    }

    /**
     * Returns all dictionary entries recorded for [root], or `null` if absent, matching Apache
     * Lucene's `Dictionary.lookupEntries(String)`.
     */
    public fun lookupEntries(root: String): com.oddlyclever.kucene.analysis.hunspell.DictEntries? {
        val raw = lookupWord(root) ?: return null
        val mapped = raw.map { entry ->
            HunspellDictEntry(
                root = entry.originalWord.ifEmpty { root },
                morphologicalData = entry.morphData,
                flags = formatFlags(entry.flags),
            )
        }
        return com.oddlyclever.kucene.analysis.hunspell.DictEntries.of(mapped)
    }

    internal fun toLowerCase(word: String): String = lowercaseLikeLucene(word)

    internal fun toTitleCase(word: String): String {
        if (word.isEmpty()) return word
        return word[0].uppercaseChar() + lowercaseLikeLucene(word.substring(1))
    }

    internal fun hasLanguage(vararg codes: String): Boolean {
        val lang = language ?: return false
        val sep = lang.indexOfAny(charArrayOf('_', '-'))
        val code = if (sep >= 0) lang.substring(0, sep) else lang
        return code in codes
    }

    internal fun hasFlag(entry: DictEntry, flag: Int): Boolean =
        flag != NO_FLAG && flag in entry.flags

    internal fun hasFlag(flags: Set<Int>, flag: Int): Boolean =
        flag != NO_FLAG && flag in flags

    internal fun parseFlags(rawFlags: String): Set<Int> {
        if (rawFlags.isEmpty()) return emptySet()
        val effective = if (aliases.isNotEmpty()) {
            val idx = rawFlags.toIntOrNull()
            if (idx != null && idx in 1..aliases.size) aliases[idx - 1] else rawFlags
        } else {
            rawFlags
        }
        val out = HashSet<Int>()
        when (flagMode) {
            FlagMode.CHAR -> for (ch in effective) out.add(ch.code)
            FlagMode.LONG -> {
                var i = 0
                while (i + 1 < effective.length) {
                    out.add((effective[i].code shl 16) or effective[i + 1].code)
                    i += 2
                }
                if (i < effective.length) out.add(effective[i].code)
            }
            FlagMode.NUM -> {
                for (tok in effective.split(',')) {
                    tok.trim().toIntOrNull()?.let { out.add(it) }
                }
            }
        }
        return out
    }

    internal fun formatFlag(flag: Int): String = when (flagMode) {
        FlagMode.CHAR -> Char(flag).toString()
        FlagMode.LONG -> Char((flag ushr 16) and 0xFFFF).toString() + Char(flag and 0xFFFF).toString()
        FlagMode.NUM -> flag.toString()
    }

    internal fun formatFlags(flags: Collection<Int>): String {
        if (flags.isEmpty()) return ""
        val printed = flags.map { formatFlag(it) }.sorted()
        return if (flagMode == FlagMode.NUM) printed.joinToString(",") else printed.joinToString("")
    }

    internal fun prefixesFor(append: String): List<AffixRule> =
        prefixesByAppend[append].orEmpty()

    internal fun suffixesFor(append: String): List<AffixRule> =
        suffixesByAppend[append].orEmpty()

    internal fun maxPrefixLength(): Int = maxPrefixLen

    internal fun maxSuffixLength(): Int = maxSuffixLen

    internal fun isSecondStagePrefix(flag: Int): Boolean = flag in secondStagePrefixFlags

    internal fun isSecondStageSuffix(flag: Int): Boolean = flag in secondStageSuffixFlags

    public companion object {
        internal const val NO_FLAG: Int = -1

        /** Builds a [HunspellDictionary] from `.aff` and `.dic` text contents. */
        public fun fromStrings(
            affix: String,
            dictionary: String,
            ignoreCase: Boolean = false,
        ): HunspellDictionary = fromStrings(affix, listOf(dictionary), ignoreCase)

        /** Builds a [HunspellDictionary] from `.aff` content and one or more `.dic` contents. */
        public fun fromStrings(
            affix: String,
            dictionaries: List<String>,
            ignoreCase: Boolean = false,
        ): HunspellDictionary {
            var flagMode = FlagMode.CHAR
            var fullStrip = false
            var complexPrefixes = false
            var checkSharpS = false
            var needAffixRaw: String? = null
            var circumfixRaw: String? = null
            var onlyInCompoundRaw: String? = null
            var keepCaseRaw: String? = null
            var forbiddenWordRaw: String? = null
            var noSuggestRaw: String? = null
            var subStandardRaw: String? = null
            var forceUCaseRaw: String? = null
            var compoundFlagRaw: String? = null
            var compoundBeginRaw: String? = null
            var compoundMiddleRaw: String? = null
            var compoundEndRaw: String? = null
            var compoundPermitRaw: String? = null
            var compoundForbidRaw: String? = null
            var compoundMin = 3
            var compoundMax = Int.MAX_VALUE
            var checkCompoundDup = false
            var checkCompoundCase = false
            var checkCompoundRep = false
            var checkCompoundTriple = false
            var simplifiedTriple = false
            var enableSplitSuggestions = true
            var maxNGramSuggestions = 4
            var maxDiff = 5
            var onlyMaxDiff = false
            var language: String? = null
            var tryChars = ""
            var neighborKeyGroups = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
            val repTable = ArrayList<HunspellRepEntry>()
            val mapTable = ArrayList<List<String>>()
            var breaks = HunspellBreaks.DEFAULT
            val rawCompoundRules = ArrayList<String>()
            val rawCheckCompoundPatterns = ArrayList<String>()
            val ignoreChars = HashSet<Char>()
            val aliases = ArrayList<String>()
            val morphAliases = ArrayList<String>()
            val iconv = ArrayList<Pair<String, String>>()
            val oconv = ArrayList<Pair<String, String>>()

            data class RawAffixRule(
                val isPrefix: Boolean,
                val flagRaw: String,
                val crossProduct: Boolean,
                val strip: String,
                val appendPart: String,
                val condition: String,
            )

            val rawAffixes = ArrayList<RawAffixRule>()

            val affLines = affix.split('\n').map { it.trimEnd('\r') }
            var lineIdx = 0
            while (lineIdx < affLines.size) {
                val rawLine = stripComment(affLines[lineIdx]).trim()
                lineIdx++
                if (rawLine.isEmpty()) continue
                val parts = splitWs(rawLine)
                val directive = parts[0]
                when (directive) {
                    "FLAG" -> if (parts.size >= 2) {
                        flagMode = when (parts[1]) {
                            "long" -> FlagMode.LONG
                            "num" -> FlagMode.NUM
                            else -> FlagMode.CHAR
                        }
                    }
                    "FULLSTRIP" -> fullStrip = true
                    "COMPLEXPREFIXES" -> complexPrefixes = true
                    "CHECKSHARPS" -> checkSharpS = true
                    "NEEDAFFIX" -> if (parts.size >= 2) needAffixRaw = parts[1]
                    "CIRCUMFIX" -> if (parts.size >= 2) circumfixRaw = parts[1]
                    "ONLYINCOMPOUND" -> if (parts.size >= 2) onlyInCompoundRaw = parts[1]
                    "KEEPCASE" -> if (parts.size >= 2) keepCaseRaw = parts[1]
                    "FORBIDDENWORD" -> if (parts.size >= 2) forbiddenWordRaw = parts[1]
                    "NOSUGGEST" -> if (parts.size >= 2) noSuggestRaw = parts[1]
                    "SUBSTANDARD" -> if (parts.size >= 2) subStandardRaw = parts[1]
                    "FORCEUCASE" -> if (parts.size >= 2) forceUCaseRaw = parts[1]
                    "COMPOUNDFLAG" -> if (parts.size >= 2) compoundFlagRaw = parts[1]
                    "COMPOUNDBEGIN" -> if (parts.size >= 2) compoundBeginRaw = parts[1]
                    "COMPOUNDMIDDLE" -> if (parts.size >= 2) compoundMiddleRaw = parts[1]
                    "COMPOUNDEND" -> if (parts.size >= 2) compoundEndRaw = parts[1]
                    "COMPOUNDPERMITFLAG" -> if (parts.size >= 2) compoundPermitRaw = parts[1]
                    "COMPOUNDFORBIDFLAG" -> if (parts.size >= 2) compoundForbidRaw = parts[1]
                    "COMPOUNDMIN" -> if (parts.size >= 2) {
                        parts[1].toIntOrNull()?.let { compoundMin = maxOf(1, it) }
                    }
                    "COMPOUNDWORDMAX" -> if (parts.size >= 2) {
                        parts[1].toIntOrNull()?.let { compoundMax = maxOf(1, it) }
                    }
                    "CHECKCOMPOUNDDUP" -> checkCompoundDup = true
                    "CHECKCOMPOUNDCASE" -> checkCompoundCase = true
                    "CHECKCOMPOUNDREP" -> checkCompoundRep = true
                    "CHECKCOMPOUNDTRIPLE" -> checkCompoundTriple = true
                    "SIMPLIFIEDTRIPLE" -> simplifiedTriple = true
                    "NOSPLITSUGS" -> enableSplitSuggestions = false
                    "MAXNGRAMSUGS" -> if (parts.size >= 2) {
                        parts[1].toIntOrNull()?.let { maxNGramSuggestions = maxOf(0, it) }
                    }
                    "MAXDIFF" -> if (parts.size >= 2) {
                        parts[1].toIntOrNull()?.let { maxDiff = it.coerceIn(0, 10) }
                    }
                    "ONLYMAXDIFF" -> onlyMaxDiff = true
                    "LANG" -> if (parts.size >= 2) language = parts[1]
                    "TRY" -> if (parts.size >= 2) tryChars = parts[1]
                    "KEY" -> if (parts.size >= 2) neighborKeyGroups = parts[1].split('|')
                    "REP" -> if (parts.size >= 2) {
                        val count = parts[1].toIntOrNull()
                        if (count != null && parts.size == 2) {
                            repeat(count) {
                                while (lineIdx < affLines.size) {
                                    val sub = stripComment(affLines[lineIdx]).trim()
                                    lineIdx++
                                    if (sub.isNotEmpty()) {
                                        val sp = splitWs(sub)
                                        if (sp.size >= 3 && sp[0] == "REP") {
                                            repTable.add(HunspellRepEntry(sp[1], sp[2]))
                                        }
                                        break
                                    }
                                }
                            }
                        } else if (parts.size >= 3) {
                            repTable.add(HunspellRepEntry(parts[1], parts[2]))
                        }
                    }
                    "MAP" -> if (parts.size >= 2) {
                        val count = parts[1].toIntOrNull()
                        if (count != null && parts.size == 2) {
                            repeat(count) {
                                while (lineIdx < affLines.size) {
                                    val sub = stripComment(affLines[lineIdx]).trim()
                                    lineIdx++
                                    if (sub.isNotEmpty()) {
                                        val sp = splitWs(sub)
                                        if (sp.size >= 2 && sp[0] == "MAP") {
                                            mapTable.add(parseMapEntry(sp[1]))
                                        }
                                        break
                                    }
                                }
                            }
                        } else {
                            mapTable.add(parseMapEntry(parts[1]))
                        }
                    }
                    "BREAK" -> if (parts.size >= 2) {
                        val count = parts[1].toIntOrNull()
                        if (count != null && parts.size == 2) {
                            val startB = LinkedHashSet<String>()
                            val endB = LinkedHashSet<String>()
                            val midB = LinkedHashSet<String>()
                            repeat(count) {
                                while (lineIdx < affLines.size) {
                                    val sub = stripComment(affLines[lineIdx]).trim()
                                    lineIdx++
                                    if (sub.isNotEmpty()) {
                                        val sp = splitWs(sub)
                                        if (sp.size >= 2 && sp[0] == "BREAK") {
                                            addBreakPattern(sp[1], startB, endB, midB)
                                        }
                                        break
                                    }
                                }
                            }
                            breaks = HunspellBreaks(startB.toList(), endB.toList(), midB.toList())
                        }
                    }
                    "COMPOUNDRULE" -> if (parts.size >= 2) {
                        val count = parts[1].toIntOrNull()
                        if (count != null && parts.size == 2) {
                            repeat(count) {
                                while (lineIdx < affLines.size) {
                                    val sub = stripComment(affLines[lineIdx]).trim()
                                    lineIdx++
                                    if (sub.isNotEmpty()) {
                                        val sp = splitWs(sub)
                                        if (sp.size >= 2 && sp[0] == "COMPOUNDRULE") {
                                            rawCompoundRules.add(sp[1])
                                        }
                                        break
                                    }
                                }
                            }
                        } else {
                            rawCompoundRules.add(parts[1])
                        }
                    }
                    "CHECKCOMPOUNDPATTERN" -> if (parts.size >= 2) {
                        val count = parts[1].toIntOrNull()
                        if (count != null && parts.size == 2) {
                            repeat(count) {
                                while (lineIdx < affLines.size) {
                                    val sub = stripComment(affLines[lineIdx]).trim()
                                    lineIdx++
                                    if (sub.isNotEmpty()) {
                                        rawCheckCompoundPatterns.add(sub)
                                        break
                                    }
                                }
                            }
                        } else if (parts.size >= 3) {
                            rawCheckCompoundPatterns.add(rawLine)
                        }
                    }
                    "IGNORE" -> if (parts.size >= 2) {
                        for (c in parts[1]) ignoreChars.add(c)
                    }
                    "AF" -> if (parts.size >= 2) {
                        val count = parts[1].toIntOrNull()
                        if (count != null && aliases.isEmpty()) {
                            repeat(count) {
                                while (lineIdx < affLines.size) {
                                    val sub = stripComment(affLines[lineIdx]).trim()
                                    lineIdx++
                                    if (sub.isNotEmpty()) {
                                        val sp = splitWs(sub)
                                        if (sp[0] == "AF" && sp.size >= 2) {
                                            aliases.add(sp[1])
                                        }
                                        break
                                    }
                                }
                            }
                        } else {
                            aliases.add(parts[1])
                        }
                    }
                    "AM" -> if (parts.size >= 2) {
                        val count = parts[1].toIntOrNull()
                        if (count != null && morphAliases.isEmpty()) {
                            repeat(count) {
                                while (lineIdx < affLines.size) {
                                    val sub = stripComment(affLines[lineIdx]).trim()
                                    lineIdx++
                                    if (sub.isNotEmpty()) {
                                        val rest = sub.removePrefix("AM").trim()
                                        morphAliases.add(rest)
                                        break
                                    }
                                }
                            }
                        } else {
                            morphAliases.add(rawLine.removePrefix("AM").trim())
                        }
                    }
                    "ICONV", "OCONV" -> if (parts.size >= 2) {
                        val target = if (directive == "ICONV") iconv else oconv
                        val count = parts[1].toIntOrNull()
                        if (count != null && parts.size == 2) {
                            repeat(count) {
                                while (lineIdx < affLines.size) {
                                    val sub = stripComment(affLines[lineIdx]).trim()
                                    lineIdx++
                                    if (sub.isNotEmpty()) {
                                        val sp = splitWs(sub)
                                        if (sp.size >= 3) {
                                            val from = if (ignoreCase) lowercaseLikeLucene(sp[1]) else sp[1]
                                            val to = if (ignoreCase) lowercaseLikeLucene(sp[2]) else sp[2]
                                            target.add(from to to)
                                        }
                                        break
                                    }
                                }
                            }
                        } else if (parts.size >= 3) {
                            val from = if (ignoreCase) lowercaseLikeLucene(parts[1]) else parts[1]
                            val to = if (ignoreCase) lowercaseLikeLucene(parts[2]) else parts[2]
                            target.add(from to to)
                        }
                    }
                    "PFX", "SFX" -> if (parts.size >= 4) {
                        val isPrefix = directive == "PFX"
                        val flagRaw = parts[1]
                        val cross = parts[2] == "Y"
                        val count = parts[3].toIntOrNull() ?: continue
                        repeat(count) {
                            while (lineIdx < affLines.size) {
                                val sub = stripComment(affLines[lineIdx]).trim()
                                lineIdx++
                                if (sub.isNotEmpty()) {
                                    val sp = splitWs(sub)
                                    if (sp.size >= 4 && (sp[0] == "PFX" || sp[0] == "SFX")) {
                                        val stripArg = if (sp[2] == "0") "" else sp[2]
                                        val appendArg = if (sp[3] == "0") "" else sp[3]
                                        val condArg = if (sp.size >= 5) sp[4] else "."
                                        rawAffixes.add(
                                            RawAffixRule(
                                                isPrefix = isPrefix,
                                                flagRaw = flagRaw,
                                                crossProduct = cross,
                                                strip = stripArg,
                                                appendPart = appendArg,
                                                condition = condArg,
                                            ),
                                        )
                                    }
                                    break
                                }
                            }
                        }
                    }
                }
            }

            fun parseSingleFlag(raw: String?): Int {
                if (raw.isNullOrEmpty()) return NO_FLAG
                return when (flagMode) {
                    FlagMode.CHAR -> raw[0].code
                    FlagMode.LONG -> if (raw.length >= 2) (raw[0].code shl 16) or raw[1].code else raw[0].code
                    FlagMode.NUM -> raw.toIntOrNull() ?: NO_FLAG
                }
            }

            fun parseFlagsString(rawFlags: String): Set<Int> {
                if (rawFlags.isEmpty()) return emptySet()
                val effective = if (aliases.isNotEmpty()) {
                    val idx = rawFlags.toIntOrNull()
                    if (idx != null && idx in 1..aliases.size) aliases[idx - 1] else rawFlags
                } else {
                    rawFlags
                }
                val out = HashSet<Int>()
                when (flagMode) {
                    FlagMode.CHAR -> for (ch in effective) out.add(ch.code)
                    FlagMode.LONG -> {
                        var i = 0
                        while (i + 1 < effective.length) {
                            out.add((effective[i].code shl 16) or effective[i + 1].code)
                            i += 2
                        }
                        if (i < effective.length) out.add(effective[i].code)
                    }
                    FlagMode.NUM -> {
                        for (tok in effective.split(',')) {
                            tok.trim().toIntOrNull()?.let { out.add(it) }
                        }
                    }
                }
                return out
            }

            val needAffix = parseSingleFlag(needAffixRaw)
            val circumfix = parseSingleFlag(circumfixRaw)
            val onlyInCompound = parseSingleFlag(onlyInCompoundRaw)
            val keepCase = parseSingleFlag(keepCaseRaw)
            val forbiddenWord = parseSingleFlag(forbiddenWordRaw)
            val noSuggest = parseSingleFlag(noSuggestRaw)
            val subStandard = parseSingleFlag(subStandardRaw)
            val forceUCase = parseSingleFlag(forceUCaseRaw)
            val compoundFlag = parseSingleFlag(compoundFlagRaw)
            val compoundBegin = parseSingleFlag(compoundBeginRaw)
            val compoundMiddle = parseSingleFlag(compoundMiddleRaw)
            val compoundEnd = parseSingleFlag(compoundEndRaw)
            val compoundPermit = parseSingleFlag(compoundPermitRaw)
            val compoundForbid = parseSingleFlag(compoundForbidRaw)

            fun parseFlagList(rawFlags: String): List<Int> {
                if (rawFlags.isEmpty()) return emptyList()
                val effective = if (aliases.isNotEmpty()) {
                    val idx = rawFlags.toIntOrNull()
                    if (idx != null && idx in 1..aliases.size) aliases[idx - 1] else rawFlags
                } else {
                    rawFlags
                }
                val out = ArrayList<Int>()
                when (flagMode) {
                    FlagMode.CHAR -> for (ch in effective) out.add(ch.code)
                    FlagMode.LONG -> {
                        var idx = 0
                        while (idx + 1 < effective.length) {
                            out.add((effective[idx].code shl 16) or effective[idx + 1].code)
                            idx += 2
                        }
                        if (idx < effective.length) out.add(effective[idx].code)
                    }
                    FlagMode.NUM -> {
                        for (tok in effective.split(',')) {
                            tok.trim().toIntOrNull()?.let { out.add(it) }
                        }
                    }
                }
                return out
            }

            val compoundRules = rawCompoundRules.map { ruleStr ->
                val items = ArrayList<HunspellCompoundRule.RuleItem>()
                var pos = 0
                while (pos < ruleStr.length) {
                    val lParen = ruleStr.indexOf('(', pos)
                    if (lParen < 0) {
                        var k = pos
                        val tokenEnd = ruleStr.indexOfAny(charArrayOf('?', '*'), k).let { if (it < 0) ruleStr.length else it }
                        val segment = ruleStr.substring(k, tokenEnd)
                        val parsed = parseFlagList(segment)
                        val q = if (tokenEnd < ruleStr.length) ruleStr[tokenEnd] else ' '
                        for (idx in parsed.indices) {
                            items.add(HunspellCompoundRule.RuleItem(parsed[idx], if (idx == parsed.lastIndex) q else ' '))
                        }
                        pos = if (tokenEnd < ruleStr.length) tokenEnd + 1 else tokenEnd
                    } else {
                        if (lParen > pos) {
                            for (f in parseFlagList(ruleStr.substring(pos, lParen))) {
                                items.add(HunspellCompoundRule.RuleItem(f, ' '))
                            }
                        }
                        val rParen = ruleStr.indexOf(')', lParen + 1)
                        require(rParen >= 0) { "Unmatched parentheses in COMPOUNDRULE: $ruleStr" }
                        val parsed = parseFlagList(ruleStr.substring(lParen + 1, rParen))
                        pos = rParen + 1
                        val q = if (pos < ruleStr.length && (ruleStr[pos] == '?' || ruleStr[pos] == '*')) {
                            ruleStr[pos++]
                        } else {
                            ' '
                        }
                        for (idx in parsed.indices) {
                            items.add(HunspellCompoundRule.RuleItem(parsed[idx], if (idx == parsed.lastIndex) q else ' '))
                        }
                    }
                }
                HunspellCompoundRule(items)
            }

            val checkCompoundPatterns = rawCheckCompoundPatterns.mapNotNull { unparsed ->
                val p = splitWs(unparsed)
                if (p.size < 3) {
                    null
                } else {
                    val sep1 = p[1].indexOf('/')
                    val endChars = if (sep1 < 0) p[1] else p[1].substring(0, sep1)
                    val endFlags = if (sep1 < 0) emptySet() else parseFlagsString(p[1].substring(sep1 + 1))
                    val sep2 = p[2].indexOf('/')
                    val beginChars = if (sep2 < 0) p[2] else p[2].substring(0, sep2)
                    val beginFlags = if (sep2 < 0) emptySet() else parseFlagsString(p[2].substring(sep2 + 1))
                    val repl = if (p.size >= 4) p[3] else null
                    HunspellCheckCompoundPattern(endChars, beginChars, endFlags, beginFlags, repl)
                }
            }

            val prefixesByAppend = HashMap<String, MutableList<AffixRule>>()
            val suffixesByAppend = HashMap<String, MutableList<AffixRule>>()
            var maxPrefixLen = 0
            var maxSuffixLen = 0
            val contFlagsByAffix = HashSet<Int>()

            for (raw in rawAffixes) {
                val flag = parseSingleFlag(raw.flagRaw)
                val slashIdx = raw.appendPart.indexOf('/')
                val rawApp = if (slashIdx >= 0) raw.appendPart.substring(0, slashIdx) else raw.appendPart
                val append = if (rawApp == "0") "" else if (ignoreCase) lowercaseLikeLucene(rawApp) else rawApp
                val contRaw = if (slashIdx >= 0) raw.appendPart.substring(slashIdx + 1) else ""
                val cont = parseFlagsString(contRaw)
                contFlagsByAffix.addAll(cont)
                val strip = if (ignoreCase) lowercaseLikeLucene(raw.strip) else raw.strip
                val cond = AffixCondition.parse(raw.condition, ignoreCase)
                val rule = AffixRule(
                    flag = flag,
                    append = append,
                    strip = strip,
                    crossProduct = raw.crossProduct,
                    contFlags = cont,
                    condition = cond,
                    flagRaw = raw.flagRaw,
                )
                if (raw.isPrefix) {
                    if (append.length > maxPrefixLen) maxPrefixLen = append.length
                    prefixesByAppend.getOrPut(append) { ArrayList() }.add(rule)
                } else {
                    if (append.length > maxSuffixLen) maxSuffixLen = append.length
                    suffixesByAppend.getOrPut(append) { ArrayList() }.add(rule)
                }
            }

            val secondStagePrefixFlags = HashSet<Int>()
            val secondStageSuffixFlags = HashSet<Int>()
            for ((_, list) in prefixesByAppend) {
                for (r in list) {
                    if (r.flag in contFlagsByAffix) secondStagePrefixFlags.add(r.flag)
                }
            }
            for ((_, list) in suffixesByAppend) {
                for (r in list) {
                    if (r.flag in contFlagsByAffix) secondStageSuffixFlags.add(r.flag)
                }
            }

            val entryMap = HashMap<String, MutableList<DictEntry>>()
            for (dicText in dictionaries) {
                val lines = dicText.split('\n').map { it.trimEnd('\r') }
                var firstLine = true
                for (rawLine in lines) {
                    val trimmed = rawLine.trim()
                    if (trimmed.isEmpty()) continue
                    if (firstLine) {
                        firstLine = false
                        if (trimmed.all { it in '0'..'9' }) continue
                    }
                    var sep = findUnescapedSlash(rawLine)
                    val endIdx = rawLine.indexOfAny(charArrayOf(' ', '\t'), startIndex = if (sep >= 0) sep + 1 else 0)
                    val wordAndFlags = if (endIdx >= 0) rawLine.substring(0, endIdx) else rawLine
                    val morphRaw = if (endIdx >= 0) rawLine.substring(endIdx + 1).trim() else ""
                    sep = findUnescapedSlash(wordAndFlags)
                    val rawWord = if (sep >= 0) wordAndFlags.substring(0, sep) else wordAndFlags
                    val unescapedWord = unescapeSlashes(rawWord)
                    val key = if (ignoreCase) lowercaseLikeLucene(unescapedWord) else unescapedWord
                    val rawFlags = if (sep >= 0) wordAndFlags.substring(sep + 1) else ""
                    val flags = parseFlagsString(rawFlags)

                    val resolvedMorph = if (morphAliases.isNotEmpty() && morphRaw.isNotEmpty() && morphRaw.all { it in '0'..'9' }) {
                        val mIdx = morphRaw.toIntOrNull()
                        if (mIdx != null && mIdx in 1..morphAliases.size) morphAliases[mIdx - 1] else morphRaw
                    } else {
                        morphRaw
                    }
                    val stemExc = extractStemException(resolvedMorph, unescapedWord)
                    entryMap.getOrPut(key) { ArrayList(1) }.add(
                        DictEntry(
                            flags = flags,
                            stemException = stemExc,
                            morphData = resolvedMorph,
                            originalWord = unescapedWord,
                        ),
                    )
                }
            }

            return HunspellDictionary(
                ignoreCase = ignoreCase,
                fullStrip = fullStrip,
                complexPrefixes = complexPrefixes,
                checkSharpS = checkSharpS,
                needAffix = needAffix,
                circumfix = circumfix,
                onlyInCompound = onlyInCompound,
                keepCase = keepCase,
                forbiddenWord = forbiddenWord,
                noSuggest = noSuggest,
                subStandard = subStandard,
                forceUCase = forceUCase,
                compoundFlag = compoundFlag,
                compoundBegin = compoundBegin,
                compoundMiddle = compoundMiddle,
                compoundEnd = compoundEnd,
                compoundPermit = compoundPermit,
                compoundForbid = compoundForbid,
                compoundMin = compoundMin,
                compoundMax = compoundMax,
                checkCompoundDup = checkCompoundDup,
                checkCompoundCase = checkCompoundCase,
                checkCompoundRep = checkCompoundRep,
                checkCompoundTriple = checkCompoundTriple,
                simplifiedTriple = simplifiedTriple,
                enableSplitSuggestions = enableSplitSuggestions,
                maxNGramSuggestions = maxNGramSuggestions,
                maxDiff = maxDiff,
                onlyMaxDiff = onlyMaxDiff,
                language = language,
                tryChars = tryChars,
                neighborKeyGroups = neighborKeyGroups,
                repTable = repTable,
                mapTable = mapTable,
                breaks = breaks,
                compoundRules = compoundRules,
                checkCompoundPatterns = checkCompoundPatterns,
                flagMode = flagMode,
                aliases = aliases,
                ignoreChars = ignoreChars,
                iconv = iconv,
                oconv = oconv,
                entries = entryMap,
                prefixesByAppend = prefixesByAppend,
                suffixesByAppend = suffixesByAppend,
                maxPrefixLen = maxPrefixLen,
                maxSuffixLen = maxSuffixLen,
                secondStagePrefixFlags = secondStagePrefixFlags,
                secondStageSuffixFlags = secondStageSuffixFlags,
            )
        }

        private fun parseMapEntry(unparsed: String): List<String> {
            val mapEntry = ArrayList<String>()
            var j = 0
            while (j < unparsed.length) {
                if (unparsed[j] == '(') {
                    val closing = unparsed.indexOf(')', j)
                    require(closing >= 0) { "Unclosed parenthesis in MAP entry: $unparsed" }
                    mapEntry.add(unparsed.substring(j + 1, closing))
                    j = closing + 1
                } else {
                    mapEntry.add(unparsed[j].toString())
                    j++
                }
            }
            return mapEntry
        }

        private fun addBreakPattern(
            raw: String,
            starting: MutableSet<String>,
            ending: MutableSet<String>,
            middle: MutableSet<String>,
        ) {
            when {
                raw.startsWith("^") -> starting.add(raw.substring(1))
                raw.endsWith("$") -> ending.add(raw.substring(0, raw.length - 1))
                else -> middle.add(raw)
            }
        }

        private fun stripComment(line: String): String {
            val hash = line.indexOf('#')
            return if (hash >= 0) line.substring(0, hash) else line
        }

        private fun splitWs(line: String): List<String> =
            line.split(Regex("""\s+""")).filter { it.isNotEmpty() }

        private fun findUnescapedSlash(line: String): Int {
            var i = 0
            while (i < line.length) {
                val c = line[i]
                if (c == '\\') {
                    i += 2
                } else if (c == '/') {
                    return i
                } else {
                    i++
                }
            }
            return -1
        }

        private fun unescapeSlashes(s: String): String {
            if ('\\' !in s) return s
            val sb = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                if (s[i] == '\\' && i + 1 < s.length && s[i + 1] == '/') {
                    sb.append('/')
                    i += 2
                } else {
                    sb.append(s[i])
                    i++
                }
            }
            return sb.toString()
        }

        private fun extractStemException(morphData: String, fallback: String): String? {
            if (morphData.isEmpty()) return null
            val start = when {
                morphData.startsWith("st:") -> 0
                else -> morphData.indexOf(" st:").let { if (it >= 0) it + 1 else -1 }
            }
            if (start < 0) return null
            val end = morphData.indexOf(' ', start + 3)
            val exc = morphData.substring(start + 3, if (end < 0) morphData.length else end)
            return exc.ifEmpty { fallback }
        }
    }
}

/**
 * Pure-Kotlin Hunspell stemmer matching Apache Lucene's
 * `org.apache.lucene.analysis.hunspell.Stemmer`.
 */
public class HunspellStemmer(
    public val dictionary: HunspellDictionary,
) {
    private enum class WordCase {
        UPPER,
        TITLE,
        MIXED,
    }

    /** Returns all morphological stems discovered for [word] using [dictionary]. */
    public fun stem(word: String): List<String> {
        val rawCleaned = if (dictionary.mayNeedInputCleaning()) dictionary.cleanInput(word) else word
        if (rawCleaned.isEmpty()) return emptyList()
        val cleaned = if (dictionary.ignoreCase) lowercaseLikeLucene(rawCleaned) else rawCleaned

        val stems = ArrayList<String>()
        doStem(cleaned, stems)

        val wordCase = caseOf(cleaned)
        if (wordCase == WordCase.UPPER || wordCase == WordCase.TITLE) {
            varyCase(cleaned, wordCase, stems)
        }
        return stems
    }

    /** Returns deduplicated morphological stems for [word], preserving discovery order. */
    public fun uniqueStems(word: String): List<String> {
        val stems = stem(word)
        if (stems.size < 2) return stems
        val seen = HashSet<String>(stems.size)
        val deduped = ArrayList<String>(stems.size)
        for (s in stems) {
            val key = if (dictionary.ignoreCase) lowercaseLikeLucene(s) else s
            if (seen.add(key)) {
                deduped.add(s)
            }
        }
        return deduped
    }

    private fun caseOf(word: String): WordCase {
        if (dictionary.ignoreCase || word.isEmpty() || !word[0].isUpperCase()) {
            return WordCase.MIXED
        }
        var lowerCount = 0
        var upperCount = 1
        for (i in 1 until word.length) {
            val c = word[i]
            if (c.isLowerCase()) lowerCount++ else if (c.isUpperCase()) upperCount++
        }
        return if (lowerCount == 0) WordCase.UPPER else WordCase.TITLE
    }

    private fun varyCase(word: String, wordCase: WordCase, out: MutableList<String>) {
        val titleForm = if (wordCase == WordCase.UPPER) foldTitle(word) else null
        if (wordCase == WordCase.UPPER) {
            val aposCase = capitalizeAfterApostrophe(titleForm!!)
            if (aposCase != null) doStem(aposCase, out)
            doStem(titleForm, out)
            if (dictionary.checkSharpS) {
                for (sharp in varySharpS(titleForm)) {
                    doStem(sharp, out)
                }
            }
        }
        val lowerSource = titleForm ?: word
        val lowerForm = foldFirstLower(lowerSource)
        doStem(lowerForm, out)
        if (wordCase == WordCase.UPPER && dictionary.checkSharpS) {
            for (sharp in varySharpS(lowerForm)) {
                doStem(sharp, out)
            }
        }
    }

    private fun foldTitle(word: String): String = buildString(word.length) {
        append(word[0])
        for (i in 1 until word.length) {
            append(lowercaseLikeLucene(word[i].toString()))
        }
    }

    private fun foldFirstLower(word: String): String = buildString(word.length) {
        append(lowercaseLikeLucene(word[0].toString()))
        append(word, 1, word.length)
    }

    private fun capitalizeAfterApostrophe(word: String): String? {
        for (i in 1 until word.length - 1) {
            if (word[i] == '\'') {
                val next = word[i + 1]
                val upper = next.uppercaseChar()
                if (upper != next) {
                    return word.substring(0, i + 1) + upper + word.substring(i + 2)
                }
            }
        }
        return null
    }

    private fun varySharpS(word: String): List<String> {
        val results = ArrayList<String>()
        fun recurse(start: Int, prefix: String, depth: Int) {
            if (depth > 5) {
                results.add(prefix + word.substring(start))
                return
            }
            val ss = word.indexOf("ss", start)
            if (ss < 0) {
                if (prefix.isNotEmpty()) {
                    results.add(prefix + word.substring(start))
                }
                return
            }
            val before = word.substring(start, ss)
            recurse(ss + 2, prefix + before + "ss", depth + 1)
            recurse(ss + 2, prefix + before + "ß", depth + 1)
        }
        recurse(0, "", 0)
        return results.filter { it != word }
    }

    private fun emitStem(word: String, entry: HunspellDictionary.DictEntry, out: MutableList<String>) {
        val base = entry.stemException ?: word
        out.add(dictionary.applyOutputConversion(base))
    }

    private fun doStem(word: String, out: MutableList<String>) {
        val direct = dictionary.lookupWord(word)
        if (direct != null) {
            for (entry in direct) {
                if (dictionary.hasFlag(entry, dictionary.needAffix)) continue
                if (dictionary.hasFlag(entry, dictionary.onlyInCompound)) continue
                emitStem(word, entry, out)
            }
        }
        removeAffixes(word, doPrefix = true, outerPrefix = null, innerPrefix = null, outerSuffix = null, out = out)
    }

    private fun removeAffixes(
        word: String,
        doPrefix: Boolean,
        outerPrefix: HunspellDictionary.AffixRule?,
        innerPrefix: HunspellDictionary.AffixRule?,
        outerSuffix: HunspellDictionary.AffixRule?,
        out: MutableList<String>,
    ) {
        val len = word.length
        val limit = if (dictionary.fullStrip) len else len - 1

        if (doPrefix) {
            val maxP = minOf(limit, dictionary.maxPrefixLength())
            for (i in 0..maxP) {
                val app = word.substring(0, i)
                for (rule in dictionary.prefixesFor(app)) {
                    if (!isAffixCompatible(rule, isPrefix = true, outerPrefix, outerSuffix)) continue
                    val remainder = word.substring(i)
                    val stripped = rule.strip + remainder
                    if (stripped.isEmpty()) continue
                    if (!rule.acceptsPrefixStem(stripped)) continue
                    applyAffix(stripped, rule, isPrefix = true, outerPrefix, innerPrefix, outerSuffix, out)
                }
            }
        }

        val maxS = minOf(limit, dictionary.maxSuffixLength())
        for (i in 0..maxS) {
            val app = word.substring(len - i)
            for (rule in dictionary.suffixesFor(app)) {
                if (outerSuffix != null && rule.flag == outerSuffix.flag) continue
                if (!isAffixCompatible(rule, isPrefix = false, outerPrefix, outerSuffix)) continue
                val remainder = word.substring(0, len - i)
                val stripped = remainder + rule.strip
                if (stripped.isEmpty()) continue
                if (!rule.acceptsSuffixStem(stripped)) continue
                applyAffix(stripped, rule, isPrefix = false, outerPrefix, innerPrefix, outerSuffix, out)
            }
        }
    }

    private fun isAffixCompatible(
        rule: HunspellDictionary.AffixRule,
        isPrefix: Boolean,
        outerPrefix: HunspellDictionary.AffixRule?,
        outerSuffix: HunspellDictionary.AffixRule?,
    ): Boolean {
        if (rule.hasFlag(dictionary.onlyInCompound)) return false
        val previousWasPrefix = outerSuffix == null && outerPrefix != null
        if (outerPrefix == null && outerSuffix == null) return true
        if (rule.crossProduct) {
            if (previousWasPrefix) return true
            if (outerSuffix != null) {
                return rule.hasFlag(outerSuffix.flag)
            }
        }
        return false
    }

    private fun needsAnotherAffix(
        affix: HunspellDictionary.AffixRule,
        previousAffix: HunspellDictionary.AffixRule?,
        isSuffix: Boolean,
        prefixRule: HunspellDictionary.AffixRule?,
    ): Boolean {
        val circumfix = dictionary.circumfix
        if (isSuffix) {
            val prefixHasCircumfix = prefixRule != null && prefixRule.hasFlag(circumfix)
            if (prefixHasCircumfix != affix.hasFlag(circumfix)) {
                return true
            }
        }
        if (affix.hasFlag(dictionary.needAffix)) {
            return !isSuffix || previousAffix == null || previousAffix.hasFlag(dictionary.needAffix)
        }
        return false
    }

    private fun applyAffix(
        word: String,
        affix: HunspellDictionary.AffixRule,
        isPrefix: Boolean,
        outerPrefixIn: HunspellDictionary.AffixRule?,
        innerPrefixIn: HunspellDictionary.AffixRule?,
        outerSuffixIn: HunspellDictionary.AffixRule?,
        out: MutableList<String>,
    ) {
        val prefixId = innerPrefixIn ?: outerPrefixIn
        val previousAffix = outerSuffixIn ?: prefixId

        var outerPrefix = outerPrefixIn
        var innerPrefix = innerPrefixIn
        var outerSuffix = outerSuffixIn
        var innerSuffix: HunspellDictionary.AffixRule? = null
        if (isPrefix) {
            if (outerPrefix == null) outerPrefix = affix else innerPrefix = affix
        } else {
            if (outerSuffix == null) outerSuffix = affix else innerSuffix = affix
        }

        val skipLookup = needsAnotherAffix(affix, previousAffix, !isPrefix, prefixId)
        if (!skipLookup) {
            processCandidate(word, affix, outerPrefix, innerPrefix, outerSuffix, out)
        }

        if (innerSuffix != null) return

        val recursionDepth =
            (if (outerSuffix != null) 1 else 0) +
                (if (innerPrefix != null) 2 else if (outerPrefix != null) 1 else 0) - 1

        if (affix.crossProduct && recursionDepth <= 1) {
            val nextDoPrefix = if (recursionDepth == 0) {
                if (isPrefix) {
                    dictionary.complexPrefixes && dictionary.isSecondStagePrefix(affix.flag)
                } else if (!dictionary.complexPrefixes && dictionary.isSecondStageSuffix(affix.flag)) {
                    false
                } else {
                    return
                }
            } else {
                if (isPrefix && dictionary.complexPrefixes) {
                    true
                } else if (isPrefix || dictionary.complexPrefixes || !dictionary.isSecondStageSuffix(affix.flag)) {
                    return
                } else {
                    false
                }
            }
            removeAffixes(word, nextDoPrefix, outerPrefix, innerPrefix, outerSuffix, out)
        }
    }

    private fun processCandidate(
        word: String,
        lastAffix: HunspellDictionary.AffixRule,
        outerPrefix: HunspellDictionary.AffixRule?,
        innerPrefix: HunspellDictionary.AffixRule?,
        outerSuffix: HunspellDictionary.AffixRule?,
        out: MutableList<String>,
    ) {
        val forms = dictionary.lookupWord(word) ?: return
        val prefixRule = innerPrefix ?: outerPrefix
        for (entry in forms) {
            val matchesLast = dictionary.hasFlag(entry, lastAffix.flag) ||
                (prefixRule != null && prefixRule.hasFlag(lastAffix.flag))
            if (!matchesLast) continue
            if (innerPrefix == null && outerPrefix != null) {
                val matchesOuterPrefix = dictionary.hasFlag(entry, outerPrefix.flag) ||
                    lastAffix.hasFlag(outerPrefix.flag)
                if (!matchesOuterPrefix) continue
            }
            if (dictionary.hasFlag(entry, dictionary.onlyInCompound)) continue
            emitStem(word, entry, out)
        }
    }
}

/**
 * Morphological stemmer filter backed by a [HunspellDictionary], matching Apache Lucene's
 * `HunspellStemFilter`.
 *
 * Implements [TokenFilter] and exposes [filterAttributed] (respecting [AttributedToken.keyword]),
 * emitting all morphological stems at the same token position (deduplicated when [dedup] is `true`
 * and ![longestOnly]), or keeping only the longest stem when [longestOnly] is `true`.
 */
public class HunspellStemFilter(
    public val dictionary: HunspellDictionary,
    public val dedup: Boolean = true,
    public val longestOnly: Boolean = false,
) : TokenFilter {
    private val effectiveDedup: Boolean = dedup && !longestOnly
    private val stemmer: HunspellStemmer = HunspellStemmer(dictionary)

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size)
        for (tok in tokens) {
            val stems = selectStems(tok.term)
            if (stems.isEmpty()) {
                out.add(tok)
            } else {
                for (stem in stems) {
                    out.add(tok.copy(term = stem, positionLength = 1))
                }
            }
        }
        return out
    }

    /**
     * Stems [tokens] while leaving any token with [AttributedToken.keyword] `== true` untouched.
     */
    public fun filterAttributed(tokens: List<AttributedToken>): List<AttributedToken> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<AttributedToken>(tokens.size)
        for (attr in tokens) {
            if (attr.keyword) {
                out.add(attr)
                continue
            }
            val stems = selectStems(attr.token.term)
            if (stems.isEmpty()) {
                out.add(attr)
            } else {
                for (stem in stems) {
                    out.add(attr.copy(token = attr.token.copy(term = stem, positionLength = 1)))
                }
            }
        }
        return out
    }

    private fun selectStems(term: String): List<String> {
        val raw = if (effectiveDedup) stemmer.uniqueStems(term) else stemmer.stem(term)
        if (raw.isEmpty()) return emptyList()
        if (longestOnly) {
            if (raw.size == 1) return raw
            val best = raw.sortedWith { a, b ->
                val lenCmp = b.length.compareTo(a.length)
                if (lenCmp != 0) lenCmp else b.compareTo(a)
            }.first()
            return listOf(best)
        }
        return raw
    }
}
