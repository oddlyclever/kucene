package com.oddlyclever.kucene.analysis

/**
 * Suggestion produced by [HunspellWordFormGenerator.compress] describing existing entries to edit,
 * new entries to add, and any extra over-generated words.
 */
public data class HunspellEntrySuggestion(
    public val entriesToEdit: List<HunspellDictEntry>,
    public val entriesToAdd: List<HunspellDictEntry>,
    public val extraGeneratedWords: List<String>,
)

/**
 * Generates inflected word forms by applying Hunspell affixes (`unmunch`) and compresses word lists
 * into minimal stem + flag rules (`munch`), matching Apache Lucene's
 * `org.apache.lucene.analysis.hunspell.WordFormGenerator`.
 */
public open class HunspellWordFormGenerator(
    public val dictionary: HunspellDictionary,
) {
    private data class AffixEntry(
        val rule: HunspellDictionary.AffixRule,
        val isPrefix: Boolean,
    ) {
        fun apply(stem: HunspellAffixedWord): HunspellAffixedWord? {
            val word = stem.word
            val strip = rule.strip
            val matches = if (isPrefix) word.startsWith(strip) else word.endsWith(strip)
            if (!matches) return null

            val stripped = if (isPrefix) {
                word.substring(strip.length)
            } else {
                word.substring(0, word.length - strip.length)
            }
            val condOk = if (isPrefix) rule.acceptsPrefixStem(stripped) else rule.acceptsSuffixStem(stripped)
            if (!condOk) return null

            val applied = if (isPrefix) rule.append + stripped else stripped + rule.append
            val prefixes = if (isPrefix) ArrayList(stem.prefixes) else stem.prefixes.toMutableList()
            val suffixes = if (isPrefix) stem.suffixes.toMutableList() else ArrayList(stem.suffixes)
            val affix = HunspellAffixedWord.Affix(rule.flagRaw)
            if (isPrefix) prefixes.add(0, affix) else suffixes.add(0, affix)
            return HunspellAffixedWord(applied, stem.dictEntry, prefixes, suffixes)
        }
    }

    private val affixesByFlag: Map<Int, List<AffixEntry>>
    private val stemmerSpeller: Hunspell = Hunspell(dictionary, HunspellTimeoutPolicy.NO_TIMEOUT)

    init {
        val grouped = HashMap<Int, MutableList<AffixEntry>>()
        for (list in dictionary.prefixesByAppend.values) {
            for (rule in list) {
                grouped.getOrPut(rule.flag) { ArrayList() }.add(AffixEntry(rule, isPrefix = true))
            }
        }
        for (list in dictionary.suffixesByAppend.values) {
            for (rule in list) {
                grouped.getOrPut(rule.flag) { ArrayList() }.add(AffixEntry(rule, isPrefix = false))
            }
        }
        affixesByFlag = grouped
    }

    /**
     * Generates all simple word forms for every dictionary entry matching [root].
     */
    public fun getAllWordForms(
        root: String,
        checkCanceled: () -> Unit = {},
    ): List<HunspellAffixedWord> {
        val result = ArrayList<HunspellAffixedWord>()
        val entries = dictionary.lookupWord(root) ?: return result
        for (entry in entries) {
            val stem = entry.originalWord.ifEmpty { root }
            result.addAll(getAllWordForms(stem, dictionary.formatFlags(entry.flags), checkCanceled))
        }
        return result
    }

    /**
     * Generates all simple word forms for [stem] assuming it carries raw [flags] formatted in
     * [dictionary]'s flag notation.
     */
    public fun getAllWordForms(
        stem: String,
        flags: String,
        checkCanceled: () -> Unit = {},
    ): List<HunspellAffixedWord> {
        val encodedFlags = dictionary.parseFlags(flags)
        if (!shouldConsiderAtAll(encodedFlags)) return emptyList()
        val entry = HunspellDictEntry(stem, "", dictionary.formatFlags(encodedFlags))
        return getAllWordForms(entry, encodedFlags, checkCanceled)
    }

    /**
     * Traverses all entries in [dictionary] and passes every derived simple word form to [consumer].
     */
    public fun generateAllSimpleWords(
        consumer: (HunspellAffixedWord) -> Unit,
        checkCanceled: () -> Unit = {},
    ) {
        for ((key, entries) in dictionary.entries) {
            for (entry in entries) {
                if (!shouldConsiderAtAll(entry.flags)) continue
                val root = entry.originalWord.ifEmpty { key }
                val flagsStr = dictionary.formatFlags(entry.flags)
                val dictEntry = HunspellDictEntry(root, entry.morphData, flagsStr)
                for (aw in getAllWordForms(dictEntry, entry.flags, checkCanceled)) {
                    consumer(aw)
                }
            }
        }
    }

    /**
     * Attempts to find a minimal set of dictionary entries and flags that generates [words] without
     * generating any word in [forbidden], returning `null` if [words] is empty or cannot be covered.
     */
    public fun compress(
        words: List<String>,
        forbidden: Set<String> = emptySet(),
        checkCanceled: () -> Unit = {},
    ): HunspellEntrySuggestion? {
        if (words.isEmpty()) return null
        require(words.none { it in forbidden }) { "'words' and 'forbidden' shouldn't intersect" }
        return WordCompressor(words, forbidden, checkCanceled).compress()
    }

    /**
     * Checks whether [derived] can be stemmed back to its original root cleanly and is not forbidden.
     */
    protected open fun canStemToOriginal(derived: HunspellAffixedWord): Boolean {
        val word = derived.word
        if (isForbiddenWord(word)) return false
        val targetStem = derived.dictEntry.root
        var foundStem = false
        var foundForbidden = false
        stemmerSpeller.removeSimpleAffixes(word) { stem, _, _, _, _ ->
            if (isForbiddenWord(stem)) {
                foundForbidden = true
                return@removeSimpleAffixes false
            }
            if (stem == targetStem) {
                foundStem = true
                return@removeSimpleAffixes false
            }
            true
        }
        return foundStem && !foundForbidden
    }

    private fun isForbiddenWord(word: String): Boolean {
        if (dictionary.forbiddenWord == HunspellDictionary.NO_FLAG) return false
        val entries = dictionary.lookupWord(word) ?: return false
        return entries.any { dictionary.hasFlag(it, dictionary.forbiddenWord) }
    }

    private fun getAllWordForms(
        entry: HunspellDictEntry,
        encodedFlags: Set<Int>,
        checkCanceled: () -> Unit,
    ): List<HunspellAffixedWord> {
        val sortedFlags = encodedFlags.toList().sorted()
        val result = ArrayList<HunspellAffixedWord>()
        val bare = HunspellAffixedWord(entry.root, entry, emptyList(), emptyList())
        checkCanceled()
        if (dictionary.needAffix !in encodedFlags) {
            result.add(bare)
        }
        result.addAll(expand(bare, sortedFlags, checkCanceled))
        return result
    }

    private fun expand(
        stem: HunspellAffixedWord,
        flags: List<Int>,
        checkCanceled: () -> Unit,
    ): List<HunspellAffixedWord> {
        val result = ArrayList<HunspellAffixedWord>()
        for (flag in flags) {
            val entries = affixesByFlag[flag] ?: continue
            val isPrefix = entries[0].isPrefix
            if (!isCompatibleWithPreviousAffixes(stem, isPrefix, flag)) continue

            for (affix in entries) {
                checkCanceled()
                val derived = affix.apply(stem) ?: continue
                val append = affix.rule.contFlags
                if (!shouldConsiderAtAll(append)) continue
                if (canStemToOriginal(derived)) {
                    result.add(derived)
                }
                if (affix.rule.crossProduct) {
                    result.addAll(expand(derived, updateFlags(flags, flag, append), checkCanceled))
                }
            }
        }
        return result
    }

    private fun shouldConsiderAtAll(flags: Collection<Int>): Boolean =
        flags.none {
            it == dictionary.compoundBegin ||
                it == dictionary.compoundMiddle ||
                it == dictionary.compoundEnd ||
                it == dictionary.forbiddenWord ||
                it == dictionary.onlyInCompound
        }

    private fun isCompatibleWithPreviousAffixes(
        stem: HunspellAffixedWord,
        isPrefix: Boolean,
        flag: Int,
    ): Boolean {
        val sameAffixes = if (isPrefix) stem.prefixes else stem.suffixes
        val size = sameAffixes.size
        if (size == 2) return false
        if (isPrefix && size == 1 && !dictionary.complexPrefixes) return false
        if (!isPrefix && stem.prefixes.isNotEmpty()) return false
        if (size == 1) {
            val firstFlag = sameAffixes[0].flag
            val matching = affixesByFlag.values.flatten().any {
                it.isPrefix == isPrefix && it.rule.flagRaw == firstFlag && it.rule.hasFlag(flag)
            }
            if (!matching) return false
        }
        return true
    }

    private fun updateFlags(flags: List<Int>, toRemove: Int, toAppend: Set<Int>): List<Int> {
        val next = LinkedHashSet<Int>()
        for (f in flags) {
            if (f != toRemove && f != dictionary.needAffix) next.add(f)
        }
        next.addAll(toAppend)
        return next.sorted()
    }

    private data class CompressorState(
        val stemToFlags: Map<String, Set<Int>>,
        val underGenerated: Int,
        val overGenerated: Int,
        val potentialCoverage: Int,
    ) : Comparable<CompressorState> {
        override fun compareTo(other: CompressorState): Int {
            var cmp = other.potentialCoverage.compareTo(potentialCoverage)
            if (cmp != 0) return cmp
            cmp = stemToFlags.size.compareTo(other.stemToFlags.size)
            if (cmp != 0) return cmp
            cmp = underGenerated.compareTo(other.underGenerated)
            if (cmp != 0) return cmp
            return overGenerated.compareTo(other.overGenerated)
        }
    }

    private inner class WordCompressor(
        words: List<String>,
        private val forbidden: Set<String>,
        private val checkCanceled: () -> Unit,
    ) {
        private val wordSet = LinkedHashSet(words)
        private val existingStems: Set<String>
        private val stemToPossibleFlags = HashMap<String, LinkedHashSet<Set<Int>>>()
        private val stemsToForms = LinkedHashMap<String, LinkedHashSet<String>>()
        private val expansionCache = HashMap<Pair<String, List<Int>>, List<String>>()

        init {
            for (word in words) {
                checkCanceled()
                stemToPossibleFlags.getOrPut(word) { LinkedHashSet() }
                stemsToForms.getOrPut(word) { LinkedHashSet() }.add(word)
                stemmerSpeller.removeSimpleAffixes(word) { candidate, outerP, innerP, outerS, innerS ->
                    val flags = LinkedHashSet<Int>()
                    if (outerP != null) flags.add(outerP.flag)
                    if (innerP != null) flags.add(innerP.flag)
                    if (outerS != null) flags.add(outerS.flag)
                    if (innerS != null) flags.add(innerS.flag)
                    if (forbidden.isEmpty() || allGenerated(candidate, flags).none { it in forbidden }) {
                        stemsToForms.getOrPut(candidate) { LinkedHashSet() }.add(word)
                        stemToPossibleFlags.getOrPut(candidate) { LinkedHashSet() }.add(flags)
                    }
                    true
                }
            }
            existingStems = stemsToForms.keys.filterTo(HashSet()) { dictionary.lookupWord(it) != null }
        }

        fun compress(): HunspellEntrySuggestion? {
            val sortedStems = stemsToForms.keys.sortedWith { a, b ->
                val aExisting = a in existingStems
                val bExisting = b in existingStems
                if (aExisting != bExisting) {
                    if (aExisting) -1 else 1
                } else {
                    stemsToForms.getValue(b).size.compareTo(stemsToForms.getValue(a).size)
                }
            }

            val queue = ArrayList<CompressorState>()
            val visited = HashSet<Map<String, Set<Int>>>()
            queue.add(CompressorState(emptyMap(), wordSet.size, 0, 0))

            var result: CompressorState? = null
            while (queue.isNotEmpty()) {
                var bestIdx = 0
                for (i in 1 until queue.size) {
                    if (queue[i] < queue[bestIdx]) bestIdx = i
                }
                val state = queue.removeAt(bestIdx)
                if (state.underGenerated == 0) {
                    result = state
                    break
                }

                for (stem in sortedStems) {
                    if (stem !in state.stemToFlags) {
                        val withStem = HashMap(state.stemToFlags).apply { put(stem, emptySet()) }
                        if (visited.add(withStem)) {
                            val next = newState(withStem)
                            if (next != null &&
                                (state.underGenerated > next.underGenerated || next.potentialCoverage > state.potentialCoverage)
                            ) {
                                queue.add(next)
                            }
                        }
                    }
                }

                if (state.potentialCoverage < wordSet.size) continue

                for ((stem, curFlags) in state.stemToFlags) {
                    for (flagGroup in stemToPossibleFlags[stem].orEmpty()) {
                        if (!curFlags.containsAll(flagGroup)) {
                            val merged = LinkedHashSet(curFlags).apply { addAll(flagGroup) }
                            val withFlags = HashMap(state.stemToFlags).apply { put(stem, merged) }
                            if (visited.add(withFlags)) {
                                val next = newState(withFlags)
                                if (next != null && state.underGenerated > next.underGenerated) {
                                    queue.add(next)
                                }
                            }
                        }
                    }
                }
            }
            return result?.let(::toSuggestion)
        }

        private fun newState(stemToFlags: Map<String, Set<Int>>): CompressorState? {
            val allGen = HashSet<String>()
            for ((stem, flags) in stemToFlags) {
                allGen.addAll(allGenerated(stem, flags))
            }
            var overGen = 0
            for (s in allGen) {
                if (s in forbidden) return null
                if (s !in wordSet) overGen++
            }
            val potCov = stemToFlags.keys
                .flatMapTo(HashSet()) { stemsToForms[it].orEmpty() }
                .size
            val underGen = wordSet.count { it !in allGen }
            return CompressorState(stemToFlags, underGen, overGen, potCov)
        }

        private fun toSuggestion(state: CompressorState): HunspellEntrySuggestion {
            val toEdit = ArrayList<HunspellDictEntry>()
            val toAdd = ArrayList<HunspellDictEntry>()
            for ((stem, flags) in state.stemToFlags) {
                addEntry(toEdit, toAdd, stem, flags)
            }

            val allGenSorted = state.stemToFlags.entries
                .flatMapTo(HashSet()) { (stem, flags) -> allGenerated(stem, flags) }
                .sorted()
            val extraGenerated = ArrayList<String>()
            for (extra in allGenSorted) {
                if (extra in wordSet || extra in existingStems) continue
                if (extra in forbidden && dictionary.forbiddenWord != HunspellDictionary.NO_FLAG) {
                    addEntry(toEdit, toAdd, extra, setOf(dictionary.forbiddenWord))
                } else {
                    extraGenerated.add(extra)
                }
            }
            return HunspellEntrySuggestion(toEdit, toAdd, extraGenerated)
        }

        private fun addEntry(
            toEdit: MutableList<HunspellDictEntry>,
            toAdd: MutableList<HunspellDictEntry>,
            stem: String,
            flags: Set<Int>,
        ) {
            val flagStr = dictionary.formatFlags(flags)
            val entry = HunspellDictEntry(stem, "", flagStr)
            if (stem in existingStems) toEdit.add(entry) else toAdd.add(entry)
        }

        private fun allGenerated(stem: String, flags: Set<Int>): List<String> {
            val normalizedKey = stem to flags.sorted()
            return expansionCache.getOrPut(normalizedKey) {
                getAllWordForms(stem, dictionary.formatFlags(flags), checkCanceled).map { it.word }
            }
        }
    }
}
