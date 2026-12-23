package com.oddlyclever.kucene.analysis

import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * Case pattern classification of a word for Hunspell spell-checking and suggestion generation,
 * matching Apache Lucene's `org.apache.lucene.analysis.hunspell.WordCase`.
 */
public enum class HunspellWordCase {
    /** All letters uppercase (e.g., `"WORD"`). */
    UPPER,

    /** First character uppercase and remaining letters lowercase (e.g., `"Word"`). */
    TITLE,

    /** All letters lowercase (e.g., `"word"`). */
    LOWER,

    /** Mixed internal capitalization (e.g., `"WoRd"` or `"wOrd"`). */
    MIXED,

    /** No cased letters (e.g., `"-"` or `"42"`). */
    NEUTRAL,
    ;

    private enum class CharCase { UPPER, LOWER, NEUTRAL }

    public companion object {
        /** Classifies the casing pattern of [word]. */
        public fun caseOf(word: CharSequence): HunspellWordCase {
            if (word.isEmpty()) return NEUTRAL
            val startCase = charCase(word[0])
            var seenUpper = false
            var seenLower = false
            for (i in 1 until word.length) {
                val cc = charCase(word[i])
                seenUpper = seenUpper || cc == CharCase.UPPER
                seenLower = seenLower || cc == CharCase.LOWER
                if (seenUpper && seenLower) break
            }
            if (seenLower && seenUpper) return MIXED
            return when (startCase) {
                CharCase.LOWER -> if (seenUpper) MIXED else LOWER
                CharCase.UPPER -> if (!seenLower) UPPER else TITLE
                CharCase.NEUTRAL -> when {
                    seenLower -> LOWER
                    seenUpper -> UPPER
                    else -> NEUTRAL
                }
            }
        }

        private fun charCase(c: Char): CharCase = when {
            c.isUpperCase() -> CharCase.UPPER
            c.isLowerCase() && c.uppercaseChar() != c -> CharCase.LOWER
            else -> CharCase.NEUTRAL
        }
    }
}

/**
 * Policy controlling behavior when [Hunspell.suggest] exceeds its configured time budget.
 */
public enum class HunspellTimeoutPolicy {
    /** Run suggestion generation without checking elapsed time. */
    NO_TIMEOUT,

    /** Return suggestions gathered so far when the time limit expires. */
    RETURN_PARTIAL_RESULT,

    /** Throw [HunspellSuggestionTimeoutException] when the time limit expires. */
    THROW_EXCEPTION,
}

/**
 * Thrown when Hunspell suggestion generation exceeds its timeout under
 * [HunspellTimeoutPolicy.THROW_EXCEPTION].
 */
public class HunspellSuggestionTimeoutException(
    message: String,
    public val partialResult: List<String>?,
) : RuntimeException(message)

/**
 * Optional hint checked during modification-based Hunspell suggestion generation to skip
 * candidates containing impossible character sequences.
 */
public fun interface HunspellFragmentChecker {
    /** Returns `true` if modifying [word] around range `[start, end)` produces an impossible fragment. */
    public fun hasImpossibleFragmentAround(word: CharSequence, start: Int, end: Int): Boolean

    public companion object {
        /** Default fragment checker allowing all candidate strings. */
        public val EVERYTHING_POSSIBLE: HunspellFragmentChecker =
            HunspellFragmentChecker { _, _, _ -> false }
    }
}

/**
 * Dictionary root and morphological metadata returned by [Hunspell.analyzeSimpleWord] and
 * [HunspellWordFormGenerator].
 */
public data class HunspellDictEntry(
    public val root: String,
    public val morphologicalData: String,
    public val flags: String = "",
) {
    /**
     * Returns all values tagged with [key] (for example `"po:"` or `"st:"`) in
     * [morphologicalData], with the [key] prefix stripped, matching Apache Lucene's
     * `DictEntry.getMorphologicalValues(String)`.
     */
    public fun getMorphologicalValues(key: String): List<String> {
        if (morphologicalData.isBlank()) return emptyList()
        val result = ArrayList<String>()
        for (token in morphologicalData.trim().split(WHITESPACE_REGEX)) {
            if (token.startsWith(key)) {
                result.add(token.substring(key.length))
            }
        }
        return result
    }

    private companion object {
        private val WHITESPACE_REGEX = Regex("\\s+")
    }
}

/**
 * Morphological decomposition of a non-compound word returned by [Hunspell.analyzeSimpleWord].
 */
public data class HunspellAffixedWord(
    public val word: String,
    public val dictEntry: HunspellDictEntry,
    public val prefixes: List<Affix>,
    public val suffixes: List<Affix>,
) {
    /** Applied prefix or suffix flag as written in the `.aff` file. */
    public data class Affix(public val flag: String)
}

internal enum class HunspellWordContext {
    SIMPLE_WORD,
    COMPOUND_BEGIN,
    COMPOUND_MIDDLE,
    COMPOUND_END,
    COMPOUND_RULE_END,
    ;

    val isCompound: Boolean
        get() = this != SIMPLE_WORD

    fun isAffixAllowedWithoutSpecialPermit(isPrefix: Boolean): Boolean =
        if (isPrefix) this == COMPOUND_BEGIN else (this == COMPOUND_END || this == COMPOUND_RULE_END)

    fun requiredFlag(dictionary: HunspellDictionary): Int = when (this) {
        COMPOUND_BEGIN -> dictionary.compoundBegin
        COMPOUND_MIDDLE -> dictionary.compoundMiddle
        COMPOUND_END -> dictionary.compoundEnd
        COMPOUND_RULE_END, SIMPLE_WORD -> HunspellDictionary.NO_FLAG
    }
}

internal data class HunspellRoot(
    val word: String,
    val entry: HunspellDictionary.DictEntry,
)

/**
 * Pure Kotlin Multiplatform Hunspell spell checker, morphological analyzer, and suggestion facade
 * matching Apache Lucene's `org.apache.lucene.analysis.hunspell.Hunspell`.
 */
public open class Hunspell(
    public val dictionary: HunspellDictionary,
    private val policy: HunspellTimeoutPolicy = HunspellTimeoutPolicy.RETURN_PARTIAL_RESULT,
    internal val checkCanceled: () -> Unit = {},
) {
    internal fun interface StemCandidateConsumer {
        fun onStem(
            stem: String,
            entry: HunspellDictionary.DictEntry,
            outerPrefix: HunspellDictionary.AffixRule?,
            innerPrefix: HunspellDictionary.AffixRule?,
            outerSuffix: HunspellDictionary.AffixRule?,
            innerSuffix: HunspellDictionary.AffixRule?,
        ): Boolean
    }

    /** Returns `true` if [word] is considered correctly spelled according to [dictionary]. */
    public fun spell(word: String): Boolean {
        checkCanceled()
        if (word.isEmpty()) return true
        val cleaned = if (dictionary.mayNeedInputCleaning()) dictionary.cleanInput(word) else word
        if (cleaned.endsWith('.')) {
            return spellWithTrailingDots(cleaned)
        }
        return spellClean(cleaned)
    }

    /** Returns all possible morphological roots for [word] (matching `hunspell -s`). */
    public fun getRoots(word: String): List<String> = HunspellStemmer(dictionary).uniqueStems(word)

    /**
     * Returns all valid simple-word affix analyses for [word], including stems, applied prefixes,
     * applied suffixes, and dictionary morphological data.
     */
    public fun analyzeSimpleWord(word: String): List<HunspellAffixedWord> {
        val result = ArrayList<HunspellAffixedWord>()
        val target = if (dictionary.ignoreCase) dictionary.toLowerCase(word) else word
        analyzeWord(target, HunspellWordContext.SIMPLE_WORD) { stem, entry, outerP, innerP, outerS, innerS ->
            val prefixes = ArrayList<HunspellAffixedWord.Affix>(2)
            val suffixes = ArrayList<HunspellAffixedWord.Affix>(2)
            if (outerP != null) prefixes.add(HunspellAffixedWord.Affix(outerP.flagRaw))
            if (innerP != null) prefixes.add(HunspellAffixedWord.Affix(innerP.flagRaw))
            if (outerS != null) suffixes.add(HunspellAffixedWord.Affix(outerS.flagRaw))
            if (innerS != null) suffixes.add(HunspellAffixedWord.Affix(innerS.flagRaw))
            val dictRoot = entry.originalWord.ifEmpty { stem }
            result.add(
                HunspellAffixedWord(
                    word = word,
                    dictEntry = HunspellDictEntry(dictRoot, entry.morphData, dictionary.formatFlags(entry.flags)),
                    prefixes = prefixes,
                    suffixes = suffixes,
                ),
            )
            true
        }
        return result
    }

    /**
     * Generates all simple inflected word forms for all dictionary entries matching [root],
     * equivalent to `unmunch`.
     */
    public fun getAllWordForms(root: String): List<HunspellAffixedWord> =
        HunspellWordFormGenerator(dictionary).getAllWordForms(root, checkCanceled)

    /**
     * Produces minimal dictionary entry/flag suggestions that generate [words], equivalent to
     * `munch`.
     */
    public fun compress(words: List<String>): HunspellEntrySuggestion? =
        HunspellWordFormGenerator(dictionary).compress(words, emptySet(), checkCanceled)

    internal fun removeSimpleAffixes(
        word: String,
        onCandidate: (
            stem: String,
            outerPrefix: HunspellDictionary.AffixRule?,
            innerPrefix: HunspellDictionary.AffixRule?,
            outerSuffix: HunspellDictionary.AffixRule?,
            innerSuffix: HunspellDictionary.AffixRule?,
        ) -> Boolean,
    ) {
        removeSimpleAffixesRec(
            word = word,
            doPrefix = true,
            outerPrefix = null,
            innerPrefix = null,
            outerSuffix = null,
            onCandidate = onCandidate,
        )
    }

    private fun removeSimpleAffixesRec(
        word: String,
        doPrefix: Boolean,
        outerPrefix: HunspellDictionary.AffixRule?,
        innerPrefix: HunspellDictionary.AffixRule?,
        outerSuffix: HunspellDictionary.AffixRule?,
        onCandidate: (
            stem: String,
            outerPrefix: HunspellDictionary.AffixRule?,
            innerPrefix: HunspellDictionary.AffixRule?,
            outerSuffix: HunspellDictionary.AffixRule?,
            innerSuffix: HunspellDictionary.AffixRule?,
        ) -> Boolean,
    ): Boolean {
        val len = word.length
        val limit = if (dictionary.fullStrip) len else len - 1

        if (doPrefix) {
            val maxP = minOf(limit, dictionary.maxPrefixLength())
            for (i in 0..maxP) {
                val app = word.substring(0, i)
                for (rule in dictionary.prefixesFor(app)) {
                    if (!isAffixCompatible(rule, isPrefix = true, outerPrefix, outerSuffix, HunspellWordContext.SIMPLE_WORD)) continue
                    val stripped = rule.strip + word.substring(i)
                    if (stripped.isEmpty() || !rule.acceptsPrefixStem(stripped)) continue
                    val nextOuterP = outerPrefix ?: rule
                    val nextInnerP = if (outerPrefix != null) rule else innerPrefix
                    val prefixId = nextInnerP ?: nextOuterP
                    if (!needsAnotherAffix(rule, outerSuffix ?: outerPrefix, false, prefixId)) {
                        if (!onCandidate(stripped, nextOuterP, nextInnerP, outerSuffix, null)) return false
                    }
                    val depth = (if (outerSuffix != null) 1 else 0) + (if (nextInnerP != null) 2 else 1) - 1
                    val nextDoPrefix = if (depth == 0) {
                        if (dictionary.complexPrefixes) {
                            if (dictionary.isSecondStagePrefix(rule.flag)) true else null
                        } else {
                            false
                        }
                    } else {
                        if (dictionary.complexPrefixes) true else null
                    }
                    if (rule.crossProduct && depth <= 1 && nextDoPrefix != null) {
                        if (!removeSimpleAffixesRec(stripped, nextDoPrefix, nextOuterP, nextInnerP, outerSuffix, onCandidate)) return false
                    }
                }
            }
        }

        val maxS = minOf(limit, dictionary.maxSuffixLength())
        for (i in 0..maxS) {
            val app = word.substring(len - i)
            for (rule in dictionary.suffixesFor(app)) {
                if (outerSuffix != null && rule.flag == outerSuffix.flag) continue
                if (!isAffixCompatible(rule, isPrefix = false, outerPrefix, outerSuffix, HunspellWordContext.SIMPLE_WORD)) continue
                val stripped = word.substring(0, len - i) + rule.strip
                if (stripped.isEmpty() || !rule.acceptsSuffixStem(stripped)) continue
                val nextOuterS = outerSuffix ?: rule
                val nextInnerS = if (outerSuffix != null) rule else null
                val prefixId = innerPrefix ?: outerPrefix
                val prevAffix = outerSuffix ?: prefixId
                if (!needsAnotherAffix(rule, prevAffix, true, prefixId)) {
                    if (!onCandidate(stripped, outerPrefix, innerPrefix, nextOuterS, nextInnerS)) return false
                }
                if (nextInnerS != null) continue
                val depth = 1 + (if (innerPrefix != null) 2 else if (outerPrefix != null) 1 else 0) - 1
                val shouldRecurse = if (depth == 0) {
                    !dictionary.complexPrefixes && dictionary.isSecondStageSuffix(rule.flag)
                } else {
                    !(dictionary.complexPrefixes || !dictionary.isSecondStageSuffix(rule.flag))
                }
                if (rule.crossProduct && depth <= 1 && shouldRecurse) {
                    if (!removeSimpleAffixesRec(stripped, false, outerPrefix, innerPrefix, nextOuterS, onCandidate)) return false
                }
            }
        }
        return true
    }

    /**
     * Computes spelling suggestions for misspelled [word] bounded by [timeLimitMs] and [policy].
     */
    public fun suggest(word: String, timeLimitMs: Long = SUGGEST_TIME_LIMIT): List<String> {
        val suggester = HunspellSuggester(dictionary)
        if (policy == HunspellTimeoutPolicy.NO_TIMEOUT) {
            return suggester.suggestNoTimeout(word, checkCanceled)
        }
        return try {
            suggester.suggestWithTimeout(word, timeLimitMs, checkCanceled)
        } catch (e: HunspellSuggestionTimeoutException) {
            if (policy == HunspellTimeoutPolicy.RETURN_PARTIAL_RESULT) {
                e.partialResult.orEmpty()
            } else {
                throw e
            }
        }
    }

    private fun spellWithTrailingDots(word: String): Boolean {
        var len = word.length - 1
        while (len > 0 && word[len - 1] == '.') {
            len--
        }
        return spellClean(word.substring(0, len)) || spellClean(word.substring(0, len + 1))
    }

    private fun spellClean(word: String): Boolean {
        if (isNumber(word)) return true
        checkSimpleWord(word, null)?.let { return it }
        if (checkCompounds(word, null)) return true

        val wc = HunspellWordCase.caseOf(word)
        if (wc == HunspellWordCase.UPPER || wc == HunspellWordCase.TITLE) {
            val foundValid = !varyCase(word, wc) { variant, origCase ->
                !checkWord(variant, origCase)
            }
            if (foundValid) return true
        }

        if (dictionary.breaks.isNotEmpty && !hasTooManyBreakOccurrences(word)) {
            return tryBreaks(word)
        }
        return false
    }

    internal fun checkWord(word: String, originalCase: HunspellWordCase? = null): Boolean {
        checkSimpleWord(word, originalCase)?.let { return it }
        return checkCompounds(word, originalCase)
    }

    internal fun checkSimpleWord(word: String, originalCase: HunspellWordCase?): Boolean? {
        val root = findStem(word, originalCase, HunspellWordContext.SIMPLE_WORD) ?: return null
        return !dictionary.hasFlag(root.entry, dictionary.forbiddenWord)
    }

    private fun checkCompounds(word: String, originalCase: HunspellWordCase?): Boolean {
        if (dictionary.compoundRules.isNotEmpty() &&
            checkCompoundRules(word, 0, ArrayList())
        ) {
            return true
        }
        if (dictionary.compoundBegin != HunspellDictionary.NO_FLAG ||
            dictionary.compoundFlag != HunspellDictionary.NO_FLAG
        ) {
            return checkCompoundsRecursive(word, originalCase, null)
        }
        return false
    }

    internal open fun findStem(
        word: String,
        originalCase: HunspellWordCase?,
        context: HunspellWordContext,
    ): HunspellRoot? {
        checkCanceled()
        val toCheck = if (context != HunspellWordContext.COMPOUND_MIDDLE &&
            context != HunspellWordContext.COMPOUND_END
        ) {
            originalCase
        } else {
            null
        }
        var found: HunspellRoot? = null
        val target = if (dictionary.ignoreCase) dictionary.toLowerCase(word) else word
        analyzeWord(target, context) { stem, entry, _, _, _, _ ->
            if (!acceptCase(toCheck, entry, stem)) {
                false
            } else if (acceptsEntry(entry)) {
                found = HunspellRoot(stem, entry)
                false
            } else {
                false
            }
        }
        return found
    }

    internal open fun acceptsEntry(entry: HunspellDictionary.DictEntry): Boolean = true

    private fun acceptCase(
        originalCase: HunspellWordCase?,
        entry: HunspellDictionary.DictEntry,
        root: String,
    ): Boolean {
        val keepCase = dictionary.hasFlag(entry, dictionary.keepCase)
        if (originalCase != null) {
            if (keepCase &&
                dictionary.checkSharpS &&
                originalCase == HunspellWordCase.TITLE &&
                'ß' in root
            ) {
                return true
            }
            return !keepCase
        }
        return true
    }

    private inner class CompoundPart(
        val prev: CompoundPart?,
        val tail: String,
        val length: Int,
        val root: HunspellRoot,
        val enablingPattern: HunspellDictionary.HunspellCheckCompoundPattern?,
    ) {
        val index: Int = if (prev == null) 1 else prev.index + 1

        fun mayCompound(
            nextRoot: HunspellRoot,
            nextPartLength: Int,
            originalCase: HunspellWordCase?,
        ): Boolean {
            val patternsOk = if (enablingPattern != null) {
                !enablingPattern.prohibitsCompounding(
                    tail,
                    length,
                    root.word,
                    root.entry.flags,
                    nextRoot.word,
                    nextRoot.entry.flags,
                )
            } else {
                dictionary.checkCompoundPatterns.none {
                    it.prohibitsCompounding(
                        tail,
                        length,
                        root.word,
                        root.entry.flags,
                        nextRoot.word,
                        nextRoot.entry.flags,
                    )
                }
            }
            if (!patternsOk) return false

            if (dictionary.checkCompoundRep &&
                isMisspelledSimpleWord(length + nextPartLength, originalCase)
            ) {
                return false
            }

            val spaceSeparated =
                tail.substring(0, length) + " " + tail.substring(length, length + nextPartLength)
            return checkSimpleWord(spaceSeparated, null) != true
        }

        private fun isMisspelledSimpleWord(len: Int, originalCase: HunspellWordCase?): Boolean {
            val word = tail.substring(0, len)
            for (entry in dictionary.repTable) {
                if (entry.isMiddle()) {
                    for (sug in entry.substitute(word)) {
                        if (findStem(sug, originalCase, HunspellWordContext.SIMPLE_WORD) != null) {
                            return true
                        }
                    }
                }
            }
            return false
        }
    }

    private fun checkCompoundsRecursive(
        word: String,
        originalCase: HunspellWordCase?,
        prev: CompoundPart?,
    ): Boolean {
        if (prev != null && prev.index > dictionary.compoundMax - 2) return false
        val limit = word.length - dictionary.compoundMin + 1
        for (breakPos in dictionary.compoundMin until limit) {
            val context = if (prev == null) HunspellWordContext.COMPOUND_BEGIN else HunspellWordContext.COMPOUND_MIDDLE
            if (mayBreakIntoCompounds(word, breakPos)) {
                val partStr = word.substring(0, breakPos)
                var stem = findStem(partStr, originalCase, context)
                if (stem == null &&
                    dictionary.simplifiedTriple &&
                    word[breakPos - 1] == word[breakPos]
                ) {
                    stem = findStem(word.substring(0, breakPos + 1), originalCase, context)
                }
                if (stem != null &&
                    !dictionary.hasFlag(stem.entry, dictionary.forbiddenWord) &&
                    (prev == null || prev.mayCompound(stem, breakPos, originalCase))
                ) {
                    val part = CompoundPart(prev, word, breakPos, stem, null)
                    if (checkCompoundsAfter(originalCase, part)) {
                        return true
                    }
                }
            }
            if (checkCompoundPatternReplacements(word, breakPos, originalCase, prev)) {
                return true
            }
        }
        return false
    }

    private fun checkCompoundPatternReplacements(
        word: String,
        pos: Int,
        originalCase: HunspellWordCase?,
        prev: CompoundPart?,
    ): Boolean {
        for (pattern in dictionary.checkCompoundPatterns) {
            val expanded = pattern.expandReplacement(word, pos)
            if (expanded != null) {
                val context = if (prev == null) HunspellWordContext.COMPOUND_BEGIN else HunspellWordContext.COMPOUND_MIDDLE
                val breakPos = pos + pattern.endLength()
                if (breakPos <= expanded.length) {
                    val stem = findStem(expanded.substring(0, breakPos), originalCase, context)
                    if (stem != null) {
                        val part = CompoundPart(prev, expanded, breakPos, stem, pattern)
                        if (checkCompoundsAfter(originalCase, part)) {
                            return true
                        }
                    }
                }
            }
        }
        return false
    }

    private fun checkCompoundsAfter(
        originalCase: HunspellWordCase?,
        prev: CompoundPart,
    ): Boolean {
        val word = prev.tail
        val breakPos = prev.length
        val remaining = word.substring(breakPos)
        val lastRoot = findStem(remaining, originalCase, HunspellWordContext.COMPOUND_END)
        if (lastRoot != null &&
            !dictionary.hasFlag(lastRoot.entry, dictionary.forbiddenWord) &&
            !(dictionary.checkCompoundDup && prev.root == lastRoot) &&
            !hasForceUCaseProblem(lastRoot, originalCase, word) &&
            prev.mayCompound(lastRoot, remaining.length, originalCase)
        ) {
            return true
        }
        return checkCompoundsRecursive(remaining, originalCase, prev)
    }

    private fun hasForceUCaseProblem(
        root: HunspellRoot,
        originalCase: HunspellWordCase?,
        word: String,
    ): Boolean {
        if (originalCase == HunspellWordCase.TITLE || originalCase == HunspellWordCase.UPPER) return false
        if (originalCase == null && word.isNotEmpty() && word[0].isUpperCase()) return false
        return dictionary.hasFlag(root.entry, dictionary.forceUCase)
    }

    private fun mayBreakIntoCompounds(word: String, breakPos: Int): Boolean {
        if (dictionary.checkCompoundCase) {
            val a = word[breakPos - 1]
            val b = word[breakPos]
            if ((a.isUpperCase() || b.isUpperCase()) && a != '-' && b != '-') {
                return false
            }
        }
        if (dictionary.checkCompoundTriple && word[breakPos - 1] == word[breakPos]) {
            if ((breakPos > 1 && word[breakPos - 2] == word[breakPos - 1]) ||
                (breakPos < word.length - 1 && word[breakPos] == word[breakPos + 1])
            ) {
                return false
            }
        }
        return true
    }

    private fun checkCompoundRules(
        word: String,
        offset: Int,
        words: MutableList<Set<Int>>,
    ): Boolean {
        if (words.size >= 100) return false
        val len = word.length - offset
        val limit = len - dictionary.compoundMin + 1
        for (breakPos in dictionary.compoundMin until limit) {
            val part = word.substring(offset, offset + breakPos)
            val entries = lookupSimpleOrNormalized(part)
            if (!entries.isNullOrEmpty()) {
                val combinedFlags = entries.flatMapTo(HashSet()) { it.flags }
                words.add(combinedFlags)
                if (mayHaveCompoundRule(words)) {
                    if (checkLastCompoundPart(word.substring(offset + breakPos), words)) {
                        return true
                    }
                    if (checkCompoundRules(word, offset + breakPos, words)) {
                        return true
                    }
                }
                words.removeAt(words.lastIndex)
            }
        }
        return false
    }

    private fun mayHaveCompoundRule(words: List<Set<Int>>): Boolean =
        dictionary.compoundRules.any { it.mayMatch(words) }

    private fun checkLastCompoundPart(tail: String, words: MutableList<Set<Int>>): Boolean {
        var found = false
        val target = if (dictionary.ignoreCase) dictionary.toLowerCase(tail) else tail
        analyzeWord(target, HunspellWordContext.COMPOUND_RULE_END) { _, entry, _, _, _, _ ->
            words.add(entry.flags)
            val matches = dictionary.compoundRules.any { it.fullyMatches(words) }
            words.removeAt(words.lastIndex)
            if (matches) {
                found = true
                false
            } else {
                true
            }
        }
        return found
    }

    private fun lookupSimpleOrNormalized(word: String): List<HunspellDictionary.DictEntry>? =
        dictionary.lookupWord(word)

    private fun tryBreaks(word: String): Boolean {
        for (br in dictionary.breaks.starting) {
            if (word.length > br.length && word.startsWith(br) && spell(word.substring(br.length))) {
                return true
            }
        }
        for (br in dictionary.breaks.ending) {
            if (word.length > br.length && word.endsWith(br) && spell(word.substring(0, word.length - br.length))) {
                return true
            }
        }
        for (br in dictionary.breaks.middle) {
            val pos = word.indexOf(br)
            if (canBeBrokenAt(word, br, pos)) return true
            if (pos > 0 && canBeBrokenAt(word, br, word.indexOf(br, pos + 1))) return true
        }
        return false
    }

    private fun hasTooManyBreakOccurrences(word: String): Boolean {
        var occurrences = 0
        for (br in dictionary.breaks.middle) {
            var pos = 0
            while (true) {
                pos = word.indexOf(br, pos)
                if (pos < 0) break
                if (++occurrences >= 10) return true
                pos += br.length
            }
        }
        return false
    }

    private fun canBeBrokenAt(word: String, breakStr: String, breakPos: Int): Boolean =
        breakPos > 0 &&
            breakPos < word.length - breakStr.length &&
            spell(word.substring(0, breakPos)) &&
            spell(word.substring(breakPos + breakStr.length))

    private fun analyzeWord(
        word: String,
        context: HunspellWordContext,
        consumer: StemCandidateConsumer,
    ): Boolean {
        if (word.isEmpty()) return true
        val direct = dictionary.lookupWord(word)
        if (direct != null) {
            for (entry in direct) {
                if (dictionary.hasFlag(entry, dictionary.needAffix)) continue
                if ((context == HunspellWordContext.COMPOUND_BEGIN || context == HunspellWordContext.COMPOUND_MIDDLE) &&
                    dictionary.hasFlag(entry, dictionary.compoundForbid)
                ) {
                    continue
                }
                if (!isRootCompatibleWithContext(context, null, entry)) continue
                if (!consumer.onStem(word, entry, null, null, null, null)) {
                    return false
                }
            }
        }
        return removeAffixes(word, doPrefix = true, null, null, null, context, consumer)
    }

    private fun removeAffixes(
        word: String,
        doPrefix: Boolean,
        outerPrefix: HunspellDictionary.AffixRule?,
        innerPrefix: HunspellDictionary.AffixRule?,
        outerSuffix: HunspellDictionary.AffixRule?,
        context: HunspellWordContext,
        consumer: StemCandidateConsumer,
    ): Boolean {
        val len = word.length
        val limit = if (dictionary.fullStrip) len else len - 1

        if (doPrefix) {
            val maxP = minOf(limit, dictionary.maxPrefixLength())
            for (i in 0..maxP) {
                val app = word.substring(0, i)
                for (rule in dictionary.prefixesFor(app)) {
                    if (!isAffixCompatible(rule, isPrefix = true, outerPrefix, outerSuffix, context)) continue
                    val stripped = rule.strip + word.substring(i)
                    if (stripped.isEmpty() || !rule.acceptsPrefixStem(stripped)) continue
                    if (!applyAffix(stripped, rule, isPrefix = true, outerPrefix, innerPrefix, outerSuffix, context, consumer)) {
                        return false
                    }
                }
            }
        }

        val maxS = minOf(limit, dictionary.maxSuffixLength())
        for (i in 0..maxS) {
            val app = word.substring(len - i)
            for (rule in dictionary.suffixesFor(app)) {
                if (outerSuffix != null && rule.flag == outerSuffix.flag) continue
                if (!isAffixCompatible(rule, isPrefix = false, outerPrefix, outerSuffix, context)) continue
                val stripped = word.substring(0, len - i) + rule.strip
                if (stripped.isEmpty() || !rule.acceptsSuffixStem(stripped)) continue
                if (!applyAffix(stripped, rule, isPrefix = false, outerPrefix, innerPrefix, outerSuffix, context, consumer)) {
                    return false
                }
            }
        }
        return true
    }

    private fun isAffixCompatible(
        rule: HunspellDictionary.AffixRule,
        isPrefix: Boolean,
        outerPrefix: HunspellDictionary.AffixRule?,
        outerSuffix: HunspellDictionary.AffixRule?,
        context: HunspellWordContext,
    ): Boolean {
        if (context.isCompound) {
            if (!isPrefix && rule.hasFlag(dictionary.compoundForbid)) return false
            if (!context.isAffixAllowedWithoutSpecialPermit(isPrefix) &&
                !rule.hasFlag(dictionary.compoundPermit)
            ) {
                return false
            }
            if (context == HunspellWordContext.COMPOUND_END &&
                !isPrefix &&
                !(outerSuffix == null && outerPrefix != null) &&
                rule.hasFlag(dictionary.onlyInCompound)
            ) {
                return false
            }
        } else if (rule.hasFlag(dictionary.onlyInCompound)) {
            return false
        }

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
            if (prefixHasCircumfix != affix.hasFlag(circumfix)) return true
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
        context: HunspellWordContext,
        consumer: StemCandidateConsumer,
    ): Boolean {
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
            val keepGoing = processCandidate(
                word, affix, outerPrefix, innerPrefix, outerSuffix, innerSuffix, context, consumer,
            )
            if (!keepGoing) return false
        }

        if (innerSuffix != null) return true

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
                    return true
                }
            } else {
                if (isPrefix && dictionary.complexPrefixes) {
                    true
                } else if (isPrefix || dictionary.complexPrefixes || !dictionary.isSecondStageSuffix(affix.flag)) {
                    return true
                } else {
                    false
                }
            }
            return removeAffixes(word, nextDoPrefix, outerPrefix, innerPrefix, outerSuffix, context, consumer)
        }
        return true
    }

    private fun processCandidate(
        word: String,
        lastAffix: HunspellDictionary.AffixRule,
        outerPrefix: HunspellDictionary.AffixRule?,
        innerPrefix: HunspellDictionary.AffixRule?,
        outerSuffix: HunspellDictionary.AffixRule?,
        innerSuffix: HunspellDictionary.AffixRule?,
        context: HunspellWordContext,
        consumer: StemCandidateConsumer,
    ): Boolean {
        val forms = dictionary.lookupWord(word) ?: return true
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
            if (!isRootCompatibleWithContext(context, lastAffix, entry)) continue
            if (!consumer.onStem(word, entry, outerPrefix, innerPrefix, outerSuffix, innerSuffix)) {
                return false
            }
        }
        return true
    }

    private fun isRootCompatibleWithContext(
        context: HunspellWordContext,
        lastAffix: HunspellDictionary.AffixRule?,
        entry: HunspellDictionary.DictEntry,
    ): Boolean {
        if (!context.isCompound && dictionary.hasFlag(entry, dictionary.onlyInCompound)) {
            return false
        }
        if (context.isCompound && context != HunspellWordContext.COMPOUND_RULE_END) {
            val cFlag = context.requiredFlag(dictionary)
            return dictionary.hasFlag(entry, cFlag) ||
                (lastAffix != null && lastAffix.hasFlag(cFlag)) ||
                dictionary.hasFlag(entry, dictionary.compoundFlag) ||
                (lastAffix != null && lastAffix.hasFlag(dictionary.compoundFlag))
        }
        return true
    }

    private fun varyCase(
        word: String,
        wordCase: HunspellWordCase,
        processor: (String, HunspellWordCase?) -> Boolean,
    ): Boolean {
        val titleForm = if (wordCase == HunspellWordCase.UPPER) dictionary.toTitleCase(word) else null
        if (wordCase == HunspellWordCase.UPPER) {
            val aposCase = capitalizeAfterApostrophe(titleForm!!)
            if (aposCase != null && !processor(aposCase, wordCase)) return false
            if (!processor(titleForm, wordCase)) return false
            if (dictionary.checkSharpS) {
                for (sharp in varySharpS(titleForm)) {
                    if (!processor(sharp, null)) return false
                }
            }
        }
        val lowerSource = titleForm ?: word
        val lowerForm = foldFirstLower(lowerSource)
        if (!processor(lowerForm, wordCase)) return false
        if (wordCase == HunspellWordCase.UPPER && dictionary.checkSharpS) {
            for (sharp in varySharpS(lowerForm)) {
                if (!processor(sharp, null)) return false
            }
        }
        return true
    }

    private fun foldFirstLower(word: String): String = buildString(word.length) {
        append(dictionary.toLowerCase(word[0].toString()))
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
                if (prefix.isNotEmpty()) results.add(prefix + word.substring(start))
                return
            }
            val before = word.substring(start, ss)
            recurse(ss + 2, prefix + before + "ss", depth + 1)
            recurse(ss + 2, prefix + before + "ß", depth + 1)
        }
        recurse(0, "", 0)
        return results.filter { it != word }
    }

    private fun isNumber(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c in '0'..'9') {
                i++
            } else if (c == '.' || c == ',' || c == '-') {
                if (i == 0 || i >= s.length - 1 || s[i + 1] !in '0'..'9') return false
                i += 2
            } else {
                return false
            }
        }
        return true
    }

    public companion object {
        internal const val SUGGEST_TIME_LIMIT: Long = 250L
    }
}

/**
 * Hunspell spelling suggestion generator combining modification-based edits (`REP`, `MAP`, `KEY`,
 * `TRY`, swaps, inserts, deletes, splits) with n-gram similarity generation, matching Apache Lucene's
 * `org.apache.lucene.analysis.hunspell.Suggester`.
 */
public class HunspellSuggester private constructor(
    private val dictionary: HunspellDictionary,
    private val fragmentChecker: HunspellFragmentChecker,
    private val proceedPastRep: Boolean,
    private val suggestibleCache: com.oddlyclever.kucene.analysis.hunspell.SuggestibleEntryCache? = null,
    private val customDictionarySuggester: com.oddlyclever.kucene.analysis.hunspell.DictionarySuggester? = null,
) {
    /** Creates a [HunspellSuggester] using [dictionary] and default suggestion options. */
    public constructor(dictionary: HunspellDictionary) : this(
        dictionary = dictionary,
        fragmentChecker = HunspellFragmentChecker.EVERYTHING_POSSIBLE,
        proceedPastRep = false,
        suggestibleCache = null,
        customDictionarySuggester = null,
    )

    /** Returns a copy using [checker] to filter impossible intermediate modification fragments. */
    public fun withFragmentChecker(checker: HunspellFragmentChecker): HunspellSuggester =
        HunspellSuggester(dictionary, checker, proceedPastRep, suggestibleCache, customDictionarySuggester)

    /**
     * Returns a copy that continues exploring edit suggestions even after exact `REP` matches are
     * found.
     */
    public fun proceedPastRep(): HunspellSuggester =
        HunspellSuggester(dictionary, fragmentChecker, proceedPastRep = true, suggestibleCache, customDictionarySuggester)

    /**
     * Returns a copy configured with a pre-built [com.oddlyclever.kucene.analysis.hunspell.SuggestibleEntryCache]
     * for faster enumeration-phase n-gram suggestions.
     */
    public fun withSuggestibleEntryCache(): HunspellSuggester =
        HunspellSuggester(
            dictionary = dictionary,
            fragmentChecker = fragmentChecker,
            proceedPastRep = proceedPastRep,
            suggestibleCache = com.oddlyclever.kucene.analysis.hunspell.SuggestibleEntryCache.buildCache(dictionary),
            customDictionarySuggester = customDictionarySuggester,
        )

    /**
     * Returns a copy using a custom [dictionarySuggester] for enumeration-phase suggestions, matching
     * Apache Lucene's `Suggester.withDictionarySuggester(DictionarySuggester)`.
     */
    public fun withDictionarySuggester(
        dictionarySuggester: com.oddlyclever.kucene.analysis.hunspell.DictionarySuggester,
    ): HunspellSuggester =
        HunspellSuggester(
            dictionary = dictionary,
            fragmentChecker = fragmentChecker,
            proceedPastRep = proceedPastRep,
            suggestibleCache = suggestibleCache ?: com.oddlyclever.kucene.analysis.hunspell.SuggestibleEntryCache.buildCache(dictionary),
            customDictionarySuggester = dictionarySuggester,
        )

    /** Computes all suggestions for [word] without enforcing a time budget. */
    public fun suggestNoTimeout(
        word: String,
        checkCanceled: () -> Unit = {},
    ): List<String> {
        val suggestions = LinkedHashSet<Suggestion>()
        return suggest(word, suggestions, handleCustomTimeout(checkCanceled, suggestions))
    }

    /**
     * Computes suggestions for [word], throwing [HunspellSuggestionTimeoutException] containing the
     * partial results if [timeLimitMs] elapses.
     */
    public fun suggestWithTimeout(
        word: String,
        timeLimitMs: Long,
        checkCanceled: () -> Unit = {},
    ): List<String> {
        val suggestions = LinkedHashSet<Suggestion>()
        val deadline = TimeSource.Monotonic.markNow() + timeLimitMs.milliseconds
        var invocationCounter = 100
        val checkTime = {
            checkCanceled()
            if (--invocationCounter <= 0) {
                if (deadline.hasPassedNow()) {
                    throw HunspellSuggestionTimeoutException(
                        "Time limit of ${timeLimitMs}ms exceeded for $word",
                        postprocess(suggestions),
                    )
                }
                invocationCounter = 100
            }
        }
        return suggest(word, suggestions, handleCustomTimeout(checkTime, suggestions))
    }

    private fun handleCustomTimeout(
        checkCanceled: () -> Unit,
        suggestions: LinkedHashSet<Suggestion>,
    ): () -> Unit = {
        try {
            checkCanceled()
        } catch (e: HunspellSuggestionTimeoutException) {
            if (e.partialResult != null) throw e
            throw HunspellSuggestionTimeoutException(e.message ?: "Suggestion timeout", postprocess(suggestions))
        }
    }

    private fun suggest(
        rawWord: String,
        suggestions: LinkedHashSet<Suggestion>,
        checkCanceled: () -> Unit,
    ): List<String> {
        checkCanceled()
        if (rawWord.length >= 100) return emptyList()
        val word = if (dictionary.mayNeedInputCleaning()) dictionary.cleanInput(rawWord) else rawWord

        val suggestionSpeller = object : Hunspell(dictionary, HunspellTimeoutPolicy.NO_TIMEOUT, checkCanceled) {
            private val compoundCache = HashMap<String, HunspellRoot?>()

            override fun acceptsEntry(entry: HunspellDictionary.DictEntry): Boolean =
                !dictionary.hasFlag(entry, dictionary.noSuggest) &&
                    !dictionary.hasFlag(entry, dictionary.subStandard)

            override fun findStem(
                word: String,
                originalCase: HunspellWordCase?,
                context: HunspellWordContext,
            ): HunspellRoot? {
                if (context == HunspellWordContext.COMPOUND_BEGIN && originalCase == null) {
                    if (word in compoundCache) return compoundCache[word]
                    val found = super.findStem(word, null, context)
                    compoundCache[word] = found
                    return found
                }
                return super.findStem(word, originalCase, context)
            }
        }

        val wordCase = HunspellWordCase.caseOf(word)
        if (dictionary.forceUCase != HunspellDictionary.NO_FLAG && wordCase == HunspellWordCase.LOWER) {
            val title = dictionary.toTitleCase(word)
            if (suggestionSpeller.spell(title)) {
                return listOf(title)
            }
        }

        val hasGoodSuggestions = ModifyingSuggester(
            speller = suggestionSpeller,
            result = suggestions,
            misspelled = word,
            wordCase = wordCase,
            fragmentChecker = fragmentChecker,
            proceedPastRep = proceedPastRep,
        ).suggest()

        if (!hasGoodSuggestions && dictionary.maxNGramSuggestions > 0) {
            val generated = if (customDictionarySuggester != null) {
                val cache = suggestibleCache
                    ?: com.oddlyclever.kucene.analysis.hunspell.SuggestibleEntryCache.buildCache(dictionary, checkCanceled)
                customDictionarySuggester.suggest(suggestionSpeller, cache, dictionary.toLowerCase(word), wordCase)
            } else {
                GeneratingSuggester(suggestionSpeller).suggest(
                    dictionary.toLowerCase(word),
                    wordCase,
                    suggestions,
                )
            }
            for (raw in generated) {
                suggestions.add(Suggestion(raw, word, wordCase, suggestionSpeller))
            }
        }

        if ('-' in word && suggestions.none { '-' in it.raw }) {
            for (raw in modifyChunksBetweenDashes(word, suggestionSpeller, checkCanceled)) {
                suggestions.add(Suggestion(raw, word, wordCase, suggestionSpeller))
            }
        }
        return postprocess(suggestions)
    }

    private fun modifyChunksBetweenDashes(
        word: String,
        speller: Hunspell,
        checkCanceled: () -> Unit,
    ): List<String> {
        val result = ArrayList<String>()
        var chunkStart = 0
        while (chunkStart < word.length) {
            var chunkEnd = word.indexOf('-', chunkStart)
            if (chunkEnd < 0) chunkEnd = word.length
            if (chunkEnd > chunkStart) {
                val chunk = word.substring(chunkStart, chunkEnd)
                if (!speller.spell(chunk)) {
                    for (chunkSug in suggestNoTimeout(chunk, checkCanceled)) {
                        val replaced = word.substring(0, chunkStart) + chunkSug + word.substring(chunkEnd)
                        if (speller.spell(replaced)) {
                            result.add(replaced)
                        }
                    }
                }
            }
            chunkStart = chunkEnd + 1
        }
        return result
    }

    private fun postprocess(suggestions: Collection<Suggestion>): List<String> {
        val out = LinkedHashSet<String>()
        for (s in suggestions) {
            out.addAll(s.result)
        }
        return out.toList()
    }

    private class Suggestion(
        val raw: String,
        misspelled: String,
        originalCase: HunspellWordCase,
        speller: Hunspell,
    ) {
        val result: List<String>

        init {
            val list = ArrayList<String>(2)
            val adjusted = adjustSuggestionCase(raw, misspelled, originalCase)
            list.add(
                cleanOutput(
                    speller,
                    if (' ' in adjusted || speller.spell(adjusted)) adjusted else raw,
                ),
            )
            if (originalCase == HunspellWordCase.UPPER &&
                speller.dictionary.checkSharpS &&
                'ß' in raw
            ) {
                list.add(cleanOutput(speller, raw))
            }
            result = list
        }

        private fun adjustSuggestionCase(
            candidate: String,
            misspelled: String,
            originalCase: HunspellWordCase,
        ): String {
            if (originalCase == HunspellWordCase.UPPER) return candidate.uppercase()
            if (misspelled.isNotEmpty() && candidate.isNotEmpty() && misspelled[0].isUpperCase()) {
                return candidate[0].uppercaseChar() + candidate.substring(1)
            }
            return candidate
        }

        private fun cleanOutput(speller: Hunspell, s: String): String =
            speller.dictionary.applyOutputConversion(s)

        override fun equals(other: Any?): Boolean =
            this === other || (other is Suggestion && raw == other.raw && result == other.result)

        override fun hashCode(): Int = 31 * raw.hashCode() + result.hashCode()
    }

    private class ModifyingSuggester(
        private val speller: Hunspell,
        private val result: LinkedHashSet<Suggestion>,
        private val misspelled: String,
        private val wordCase: HunspellWordCase,
        private val fragmentChecker: HunspellFragmentChecker,
        private val proceedPastRep: Boolean,
    ) {
        private enum class GradedSuggestions { None, Normal, Best }

        private val tryChars: CharArray = speller.dictionary.tryChars.toCharArray()
        private val tried = HashSet<String>()

        fun suggest(): Boolean {
            val low = if (wordCase != HunspellWordCase.LOWER) {
                speller.dictionary.toLowerCase(misspelled)
            } else {
                misspelled
            }
            if (wordCase == HunspellWordCase.UPPER || wordCase == HunspellWordCase.MIXED) {
                trySuggestion(low)
            }
            var hasGoodSuggestions = tryVariationsOf(misspelled)
            if (wordCase == HunspellWordCase.TITLE) {
                hasGoodSuggestions = hasGoodSuggestions or tryVariationsOf(low)
            } else if (wordCase == HunspellWordCase.UPPER) {
                hasGoodSuggestions = hasGoodSuggestions or tryVariationsOf(low)
                hasGoodSuggestions = hasGoodSuggestions or tryVariationsOf(speller.dictionary.toTitleCase(misspelled))
            } else if (wordCase == HunspellWordCase.MIXED && misspelled.isNotEmpty()) {
                val dot = misspelled.indexOf('.')
                if (dot > 0 && dot < misspelled.length - 1) {
                    val afterDot = misspelled.substring(dot + 1)
                    if (HunspellWordCase.caseOf(afterDot) == HunspellWordCase.TITLE) {
                        result.add(createSuggestion(misspelled.substring(0, dot + 1) + " " + afterDot))
                    }
                }
                val first = misspelled[0]
                val capitalized = first.isUpperCase()
                if (capitalized) {
                    hasGoodSuggestions = hasGoodSuggestions or tryVariationsOf(
                        speller.dictionary.toLowerCase(first.toString()) + misspelled.substring(1),
                    )
                }
                hasGoodSuggestions = hasGoodSuggestions or tryVariationsOf(low)
                if (capitalized) {
                    hasGoodSuggestions = hasGoodSuggestions or tryVariationsOf(speller.dictionary.toTitleCase(low))
                }
                val reordered = ArrayList<Suggestion>(result.size)
                for (candidate in result) {
                    val changed = capitalizeAfterSpace(candidate.raw)
                    if (changed == null) reordered.add(candidate) else reordered.add(0, changed)
                }
                result.clear()
                result.addAll(reordered)
            }
            return hasGoodSuggestions
        }

        private fun createSuggestion(candidate: String): Suggestion =
            Suggestion(candidate, misspelled, wordCase, speller)

        private fun capitalizeAfterSpace(candidate: String): Suggestion? {
            val space = candidate.indexOf(' ')
            val tail = candidate.length - space - 1
            if (space > 0 &&
                tail >= 0 &&
                misspelled.length >= tail &&
                !misspelled.regionMatches(misspelled.length - tail, candidate, space + 1, tail)
            ) {
                return createSuggestion(
                    candidate.substring(0, space + 1) +
                        candidate[space + 1].uppercaseChar() +
                        candidate.substring(space + 2),
                )
            }
            return null
        }

        private fun tryVariationsOf(word: String): Boolean {
            var hasGoodSuggestions = trySuggestion(word.uppercase())
            val repResult = tryRep(word)
            if (repResult == GradedSuggestions.Best && !proceedPastRep) return true
            hasGoodSuggestions = hasGoodSuggestions or (repResult != GradedSuggestions.None)

            if (speller.dictionary.mapTable.isNotEmpty()) {
                enumerateMapReplacements(word, "", 0)
            }
            trySwappingChars(word)
            tryLongSwap(word)
            tryNeighborKeys(word)
            tryRemovingChar(word)
            tryAddingChar(word)
            tryMovingChar(word)
            tryReplacingChar(word)
            tryTwoDuplicateChars(word)

            val goodSplit = checkDictionaryForSplitSuggestions(word)
            if (goodSplit.isNotEmpty()) {
                val copy = ArrayList(result)
                result.clear()
                result.addAll(goodSplit)
                if (hasGoodSuggestions) result.addAll(copy)
                hasGoodSuggestions = true
            }
            if (!hasGoodSuggestions && speller.dictionary.enableSplitSuggestions) {
                trySplitting(word)
            }
            return hasGoodSuggestions
        }

        private fun tryRep(word: String): GradedSuggestions {
            var hasBest = false
            val before = result.size
            for (entry in speller.dictionary.repTable) {
                for (rawCandidate in entry.substitute(word)) {
                    val candidate = rawCandidate.trim()
                    if (trySuggestion(candidate)) {
                        hasBest = true
                        continue
                    }
                    if (' ' in candidate && candidate.split(' ').all { checkSimpleWord(it) }) {
                        result.add(createSuggestion(candidate))
                    }
                }
            }
            if (hasBest) return GradedSuggestions.Best
            return if (result.size > before) GradedSuggestions.Normal else GradedSuggestions.None
        }

        private fun enumerateMapReplacements(word: String, accumulated: String, offset: Int) {
            if (offset == word.length) {
                trySuggestion(accumulated)
                return
            }
            val length = accumulated.length
            for (entries in speller.dictionary.mapTable) {
                for (entry in entries) {
                    if (word.startsWith(entry, offset)) {
                        for (replacement in entries) {
                            if (entry != replacement) {
                                val next = accumulated + replacement
                                val end = length + replacement.length
                                if (!fragmentChecker.hasImpossibleFragmentAround(next, length, end)) {
                                    enumerateMapReplacements(word, next, offset + entry.length)
                                }
                            }
                        }
                    }
                }
            }
            val next = accumulated + word[offset]
            if (!fragmentChecker.hasImpossibleFragmentAround(next, length, length + 1)) {
                enumerateMapReplacements(word, next, offset + 1)
            }
        }

        private fun checkSimpleWord(part: String): Boolean =
            speller.checkSimpleWord(part, null) == true

        private fun trySwappingChars(word: String) {
            val length = word.length
            for (i in 0 until length - 1) {
                val c1 = word[i]
                val c2 = word[i + 1]
                trySuggestion(word.substring(0, i) + c2 + c1 + word.substring(i + 2))
            }
            if (length == 4 || length == 5) {
                val candidate = word.toCharArray()
                candidate[0] = word[1]
                candidate[1] = word[0]
                candidate[length - 1] = word[length - 2]
                candidate[length - 2] = word[length - 1]
                trySuggestion(candidate.concatToString())
                if (length == 5) {
                    candidate[0] = word[0]
                    candidate[1] = word[2]
                    candidate[2] = word[1]
                    trySuggestion(candidate.concatToString())
                }
            }
        }

        private fun tryNeighborKeys(word: String) {
            for (i in 0 until word.length) {
                val c = word[i]
                val up = c.uppercaseChar()
                if (up != c) {
                    trySuggestion(word.substring(0, i) + up + word.substring(i + 1))
                }
                for (group in speller.dictionary.neighborKeyGroups) {
                    if (c in group) {
                        for (j in 0 until group.length) {
                            if (group[j] != c) {
                                tryModifiedSuggestion(i, word.substring(0, i) + group[j] + word.substring(i + 1))
                            }
                        }
                    }
                }
            }
        }

        private fun tryModifiedSuggestion(modOffset: Int, candidate: String) {
            if (!fragmentChecker.hasImpossibleFragmentAround(candidate, modOffset, modOffset + 1)) {
                trySuggestion(candidate)
            }
        }

        private fun tryLongSwap(word: String) {
            for (i in 0 until word.length) {
                var j = i + 2
                while (j < word.length && j <= i + MAX_CHAR_DISTANCE) {
                    val c1 = word[i]
                    val c2 = word[j]
                    trySuggestion(
                        word.substring(0, i) + c2 + word.substring(i + 1, j) + c1 + word.substring(j + 1),
                    )
                    j++
                }
            }
        }

        private fun tryRemovingChar(word: String) {
            if (word.length <= 1) return
            for (i in 0 until word.length) {
                trySuggestion(word.substring(0, i) + word.substring(i + 1))
            }
        }

        private fun tryAddingChar(word: String) {
            for (i in 0..word.length) {
                val prefix = word.substring(0, i)
                val suffix = word.substring(i)
                for (toInsert in tryChars) {
                    tryModifiedSuggestion(prefix.length, prefix + toInsert + suffix)
                }
            }
        }

        private fun tryMovingChar(word: String) {
            for (i in 0 until word.length) {
                val prefix = word.substring(0, i)
                var j = i + 2
                while (j < word.length && j <= i + MAX_CHAR_DISTANCE) {
                    trySuggestion(prefix + word.substring(i + 1, j) + word[i] + word.substring(j))
                    trySuggestion(prefix + word[j] + word.substring(i, j) + word.substring(j + 1))
                    j++
                }
                if (i < word.length - 1) {
                    trySuggestion(prefix + word.substring(i + 1) + word[i])
                }
            }
        }

        private fun tryReplacingChar(word: String) {
            for (i in 0 until word.length) {
                val prefix = word.substring(0, i)
                val suffix = word.substring(i + 1)
                for (toInsert in tryChars) {
                    if (toInsert != word[i]) {
                        tryModifiedSuggestion(prefix.length, prefix + toInsert + suffix)
                    }
                }
            }
        }

        private fun tryTwoDuplicateChars(word: String) {
            var dupLen = 0
            for (i in 2 until word.length) {
                if (word[i] == word[i - 2]) {
                    dupLen++
                    if (dupLen == 3 || (dupLen == 2 && i >= 4)) {
                        trySuggestion(word.substring(0, i - 1) + word.substring(i + 1))
                        dupLen = 0
                    }
                } else {
                    dupLen = 0
                }
            }
        }

        private fun checkDictionaryForSplitSuggestions(word: String): List<Suggestion> {
            val splits = ArrayList<Suggestion>()
            for (i in 1 until word.length - 1) {
                val w1 = word.substring(0, i)
                val w2 = word.substring(i)
                val spaced = "$w1 $w2"
                if (speller.checkWord(spaced)) splits.add(createSuggestion(spaced))
                if (shouldSplitByDash()) {
                    val dashed = "$w1-$w2"
                    if (speller.checkWord(dashed)) splits.add(createSuggestion(dashed))
                }
            }
            return splits
        }

        private fun trySplitting(word: String) {
            for (i in 1 until word.length) {
                val w1 = word.substring(0, i)
                val w2 = word.substring(i)
                if (checkSimpleWord(w1) && checkSimpleWord(w2)) {
                    result.add(createSuggestion("$w1 $w2"))
                    if (w1.length > 1 && w2.length > 1 && shouldSplitByDash()) {
                        result.add(createSuggestion("$w1-$w2"))
                    }
                }
            }
        }

        private fun shouldSplitByDash(): Boolean =
            '-' in speller.dictionary.tryChars || 'a' in speller.dictionary.tryChars

        private fun trySuggestion(candidate: String): Boolean =
            tried.add(candidate) && speller.checkWord(candidate) && result.add(createSuggestion(candidate))

        companion object {
            const val MAX_CHAR_DISTANCE: Int = 4
        }
    }

    private class GeneratingSuggester(
        private val speller: Hunspell,
    ) {
        private val dictionary: HunspellDictionary = speller.dictionary

        private data class Weighted(
            val word: String,
            val score: Int,
            val entry: HunspellDictionary.DictEntry? = null,
        ) : Comparable<Weighted> {
            override fun compareTo(other: Weighted): Int {
                val cmp = other.score.compareTo(score)
                return if (cmp != 0) cmp else word.compareTo(other.word)
            }
        }

        fun suggest(
            word: String,
            originalCase: HunspellWordCase,
            prevSuggestions: Set<Suggestion>,
        ): List<String> {
            val roots = findSimilarDictionaryEntries(word, originalCase)
            val expanded = expandRoots(word, roots)
            val bySimilarity = rankBySimilarity(word, expanded)
            return getMostRelevantSuggestions(bySimilarity, prevSuggestions)
        }

        private fun findSimilarDictionaryEntries(
            word: String,
            originalCase: HunspellWordCase,
        ): List<Weighted> {
            val ignoreTitleCaseRoots = originalCase == HunspellWordCase.LOWER && !dictionary.hasLanguage("de")
            val minLen = maxOf(1, word.length - MAX_ROOT_LENGTH_DIFF)
            val maxLen = word.length + MAX_ROOT_LENGTH_DIFF

            val trigramCounts = HashMap<String, Int>()
            for (start in 0 until word.length) {
                val limit = minOf(word.length, start + 3)
                for (end in start + 1..limit) {
                    val sub = word.substring(start, end)
                    trigramCounts[sub] = (trigramCounts[sub] ?: 0) + 1
                }
            }

            fun trigramScore(lowerRoot: String): Int {
                if (trigramCounts.isEmpty()) return 0
                val seen = HashSet<String>()
                var score = 0
                for (start in 0 until lowerRoot.length) {
                    val limit = minOf(lowerRoot.length, start + 3)
                    for (end in start + 1..limit) {
                        val sub = lowerRoot.substring(start, end)
                        val cnt = trigramCounts[sub]
                        if (cnt != null && seen.add(sub)) {
                            score += cnt
                        }
                    }
                }
                return score
            }

            val topRoots = ArrayList<Weighted>()
            for ((key, list) in dictionary.entries) {
                for (entry in list) {
                    if (dictionary.hasFlag(entry, dictionary.noSuggest) ||
                        dictionary.hasFlag(entry, dictionary.subStandard) ||
                        dictionary.hasFlag(entry, dictionary.forbiddenWord) ||
                        dictionary.hasFlag(entry, dictionary.onlyInCompound)
                    ) {
                        continue
                    }
                    val rootWord = entry.originalWord.ifEmpty { key }
                    if (rootWord.length !in minLen..maxLen) continue
                    val rootCase = HunspellWordCase.caseOf(rootWord)
                    if (ignoreTitleCaseRoots && rootCase == HunspellWordCase.TITLE) continue

                    val lowerRoot = dictionary.toLowerCase(rootWord)
                    val ngramSc = trigramScore(lowerRoot)
                    if (ngramSc == 0) continue

                    val sc = ngramSc + commonPrefix(word, rootWord) - longerWorsePenalty(word.length, rootWord.length)
                    speller.checkCanceled()
                    topRoots.add(Weighted(rootWord, sc, entry))
                }
            }
            topRoots.sort()
            return if (topRoots.size > MAX_ROOTS) topRoots.subList(0, MAX_ROOTS) else topRoots
        }

        private fun expandRoots(misspelled: String, roots: List<Weighted>): List<Weighted> {
            val thresh = calcThreshold(misspelled)
            val expanded = LinkedHashMap<String, Weighted>()
            for (weighted in roots) {
                for (guess in expandRoot(weighted.word, weighted.entry!!, misspelled)) {
                    val lower = dictionary.toLowerCase(guess)
                    val sc = anyMismatchNgram(misspelled.length, misspelled, lower, false) +
                        commonPrefix(misspelled, guess)
                    if (sc > thresh) {
                        val existing = expanded[guess]
                        if (existing == null || sc > existing.score) {
                            expanded[guess] = Weighted(guess, sc)
                        }
                    }
                }
            }
            return expanded.values.sorted().take(MAX_GUESSES)
        }

        private fun expandRoot(
            rootWord: String,
            entry: HunspellDictionary.DictEntry,
            misspelled: String,
        ): List<String> {
            val crossProducts = ArrayList<String>()
            val result = LinkedHashSet<String>()
            if (!dictionary.hasFlag(entry, dictionary.needAffix)) {
                result.add(rootWord)
            }

            // Matching suffixes by substring of misspelled tail
            val maxSLen = minOf(misspelled.length, dictionary.maxSuffixLength())
            for (sLen in 0..maxSLen) {
                val suffix = misspelled.substring(misspelled.length - sLen)
                for (rule in dictionary.suffixesFor(suffix)) {
                    val stripLen = rule.strip.length
                    if (rootWord.length < stripLen) continue
                    val stemPart = rootWord.substring(0, rootWord.length - stripLen)
                    if (!hasCompatibleFlags(entry, rule) ||
                        !rule.acceptsSuffixStem(stemPart)
                    ) {
                        continue
                    }
                    val withSuffix = stemPart + suffix
                    result.add(withSuffix)
                    if (rule.crossProduct) crossProducts.add(withSuffix)
                }
            }

            val maxPLen = minOf(misspelled.length, dictionary.maxPrefixLength())
            for (pLen in 0..maxPLen) {
                val prefix = misspelled.substring(0, pLen)
                for (rule in dictionary.prefixesFor(prefix)) {
                    val stripLen = rule.strip.length
                    if (rule.crossProduct && dictionary.hasFlag(entry, rule.flag)) {
                        for (suffixed in crossProducts) {
                            if (suffixed.length >= stripLen &&
                                rule.acceptsPrefixStem(suffixed.substring(stripLen))
                            ) {
                                result.add(prefix + suffixed.substring(stripLen))
                            }
                        }
                    }
                    if (rootWord.length >= stripLen &&
                        hasCompatibleFlags(entry, rule) &&
                        rule.acceptsPrefixStem(rootWord.substring(stripLen))
                    ) {
                        result.add(prefix + rootWord.substring(stripLen))
                    }
                }
            }

            return result.take(MAX_WORDS)
        }

        private fun hasCompatibleFlags(
            entry: HunspellDictionary.DictEntry,
            rule: HunspellDictionary.AffixRule,
        ): Boolean {
            if (!dictionary.hasFlag(entry, rule.flag)) return false
            return !rule.hasFlag(dictionary.needAffix) &&
                !rule.hasFlag(dictionary.circumfix) &&
                !rule.hasFlag(dictionary.onlyInCompound)
        }

        private fun rankBySimilarity(word: String, expanded: List<Weighted>): List<Weighted> {
            val fact = (10.0 - dictionary.maxDiff) / 5.0
            val bySimilarity = ArrayList<Weighted>(expanded.size)
            for (weighted in expanded) {
                val guess = weighted.word
                val lower = dictionary.toLowerCase(guess)
                if (lower == word) {
                    bySimilarity.add(Weighted(guess, weighted.score + 2000))
                    break
                }
                val re = anyMismatchNgram(2, word, lower, true) + anyMismatchNgram(2, lower, word, true)
                val score = 2 * lcs(word, lower) -
                    abs(word.length - lower.length) +
                    commonCharacterPositionScore(word, lower) +
                    commonPrefix(word, lower) +
                    anyMismatchNgram(4, word, lower, false) +
                    re +
                    if (re < (word.length + lower.length) * fact) -1000 else 0
                bySimilarity.add(Weighted(guess, score))
            }
            bySimilarity.sort()
            return bySimilarity
        }

        private fun getMostRelevantSuggestions(
            bySimilarity: List<Weighted>,
            prevSuggestions: Set<Suggestion>,
        ): List<String> {
            val result = ArrayList<String>()
            var hasExcellent = false
            for (weighted in bySimilarity) {
                if (weighted.score > 1000) {
                    hasExcellent = true
                } else if (hasExcellent) {
                    break
                }
                val bad = weighted.score < -100
                if (bad && (result.isNotEmpty() || dictionary.onlyMaxDiff)) break

                if (prevSuggestions.none { it.raw in weighted.word } &&
                    result.none { it in weighted.word } &&
                    speller.checkWord(weighted.word)
                ) {
                    result.add(weighted.word)
                    if (result.size >= dictionary.maxNGramSuggestions) break
                }
                if (bad) break
            }
            return result
        }

        private fun calcThreshold(word: String): Int {
            var thresh = 0
            for (sp in 1..3) {
                val mw = word.toCharArray()
                var k = sp
                while (k < word.length) {
                    mw[k] = '*'
                    k += 4
                }
                thresh += anyMismatchNgram(word.length, word, mw.concatToString(), false)
            }
            return thresh / 3 - 1
        }

        private fun commonPrefix(s1: String, s2: String): Int {
            var i = 0
            val limit = minOf(s1.length, s2.length)
            while (i < limit && s1[i] == s2[i]) i++
            return i
        }

        private fun longerWorsePenalty(len1: Int, len2: Int): Int =
            maxOf((len2 - len1) - 2, 0)

        private fun anyMismatchNgram(n: Int, s1: String, s2: String, weighted: Boolean): Int =
            ngramScore(n, s1, s2, weighted) - maxOf(abs(s2.length - s1.length) - 2, 0)

        private fun ngramScore(n: Int, s1: String, s2: String, weighted: Boolean): Int {
            val l1 = s1.length
            var score = 0
            val lastStarts = IntArray(l1)
            for (j in 1..n) {
                var ns = 0
                for (i in 0..(l1 - j)) {
                    if (lastStarts[i] >= 0) {
                        val pos = indexOfSubstring(s2, lastStarts[i], s1, i, j)
                        lastStarts[i] = pos
                        if (pos >= 0) {
                            ns++
                            continue
                        }
                    }
                    if (weighted) {
                        ns--
                        if (i == 0 || i == l1 - j) ns--
                    }
                }
                score += ns
                if (ns < 2 && !weighted) break
            }
            return score
        }

        private fun indexOfSubstring(
            haystack: String,
            haystackPos: Int,
            needle: String,
            needlePos: Int,
            len: Int,
        ): Int {
            if (len == 0) return haystackPos
            val c = needle[needlePos]
            val limit = haystack.length - len
            for (i in haystackPos..limit) {
                if (haystack[i] == c && haystack.regionMatches(i + 1, needle, needlePos + 1, len - 1)) {
                    return i
                }
            }
            return -1
        }

        private fun lcs(s1: String, s2: String): Int {
            val lengths = IntArray(s2.length + 1)
            for (i in 1..s1.length) {
                var prev = 0
                for (j in 1..s2.length) {
                    val cur = lengths[j]
                    lengths[j] = if (s1[i - 1] == s2[j - 1]) prev + 1 else maxOf(cur, lengths[j - 1])
                    prev = cur
                }
            }
            return lengths[s2.length]
        }

        private fun commonCharacterPositionScore(s1: String, s2: String): Int {
            var num = 0
            var diffPos1 = -1
            var diffPos2 = -1
            var diff = 0
            var i = 0
            while (i < s1.length && i < s2.length) {
                if (s1[i] == s2[i]) {
                    num++
                } else {
                    if (diff == 0) diffPos1 = i else if (diff == 1) diffPos2 = i
                    diff++
                }
                i++
            }
            val commonScore = if (num > 0) 1 else 0
            if (diff == 2 &&
                i == s1.length &&
                i == s2.length &&
                s1[diffPos1] == s2[diffPos2] &&
                s1[diffPos2] == s2[diffPos1]
            ) {
                return commonScore + 10
            }
            return commonScore
        }

        companion object {
            const val MAX_ROOTS: Int = 100
            const val MAX_WORDS: Int = 100
            const val MAX_GUESSES: Int = 200
            const val MAX_ROOT_LENGTH_DIFF: Int = 4
        }
    }
}
