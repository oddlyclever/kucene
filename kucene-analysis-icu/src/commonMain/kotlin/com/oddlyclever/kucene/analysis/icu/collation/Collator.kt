package com.oddlyclever.kucene.analysis.icu.collation

/** Collation sort key bytes, like ICU's `RawCollationKey`: the key is `bytes[0 until size]`. */
public class RawCollationKey(public var bytes: ByteArray = ByteArray(0), public var size: Int = 0)

/**
 * Where ICU collation data comes from: the root collation (`ucadata.icu`) and locale tailorings. The data ships in the
 * optional `com.oddlyclever.kucene:kucene-analysis-icu-collation` artifact; install it once at startup.
 */
public interface ICUCollationDataSource {
    /** ICU's `coll/ucadata.icu`. */
    public fun rootData(): ByteArray

    /** Each collation bundle as `name|defaultType|type=tailoring,...;`, tailorings named as [tailoringData] takes them, `root` or `missing`. */
    public fun tailoringIndex(): String

    /** A tailoring's `%%CollationBin` binary by name. */
    public fun tailoringData(name: String): ByteArray?

    /**
     * The collation rule string (`Sequence`) for [localeID] and [collationType] (resolved with ICU
     * bundle fallback, as ICU4J's `CollationLoader.loadRules` does), or `null` if none is available.
     */
    public fun collationRules(localeID: String, collationType: String): String? = null
}

/** The registered collation data, like ICU's built-in data loading. */
public object ICUCollationData {
    private var source: ICUCollationDataSource? = null
    private var root: CollationTailoring? = null

    /** Makes [data] the source of collation data. */
    public fun register(data: ICUCollationDataSource) {
        source = data
        root = null
        bundles = null
        tailorings.clear()
    }

    /** Whether collation data is registered. */
    public val isAvailable: Boolean get() = source != null

    private class Bundle(val defaultType: String, val types: Map<String, String>)

    private var bundles: Map<String, Bundle>? = null
    private val tailorings = HashMap<String, CollationTailoring>()

    private fun bundles(): Map<String, Bundle> {
        bundles?.let { return it }
        val m = HashMap<String, Bundle>()
        for (entry in source!!.tailoringIndex().split(';')) {
            if (entry.isEmpty()) continue
            val (name, defaultType, types) = entry.split('|')
            m[name] = Bundle(defaultType, types.split(',').filter { it.isNotEmpty() }.associate { it.substringBefore('=') to it.substringAfter('=') })
        }
        bundles = m
        return m
    }

    /** ICU's `ULocale.getName()` for the locale IDs Kucene accepts: `de`, `de-AT`, `zh_Hant_TW`, `de@collation=phonebook`. */
    internal fun canonicalName(locale: String): Pair<String, Map<String, String>> {
        val at = locale.indexOf('@')
        val basePart = (if (at >= 0) locale.substring(0, at) else locale).replace('-', '_')
        val keywords = if (at < 0) emptyMap() else locale.substring(at + 1).split(';').filter { '=' in it }
            .associate { it.substringBefore('=').trim().lowercase() to it.substringAfter('=').trim() }
        val parts = basePart.split('_')
        val out = ArrayList<String>()
        var i = 0
        out += parts[0].lowercase()
        i++
        if (i < parts.size && parts[i].length == 4 && parts[i].all { it.isLetter() }) {
            out += parts[i].lowercase().replaceFirstChar { it.uppercaseChar() }
            i++
        }
        while (i < parts.size) {
            out += parts[i].uppercase()
            i++
        }
        var name = out.joinToString("_")
        while (name.endsWith("_")) name = name.dropLast(1)
        return name to keywords
    }

    /** ICU's `CollationLoader.loadTailoring`: the tailoring for [locale], with bundle fallback to root. */
    internal fun tailoring(locale: String): CollationTailoring {
        val root = root()
        val (name, keywords) = canonicalName(locale)
        if ((name.isEmpty() || name == "root") && keywords.isEmpty()) return root
        val all = bundles()
        var candidate = if (name.isEmpty()) "root" else name
        var bundle = all[candidate]
        while (bundle == null) {
            val cut = candidate.lastIndexOf('_')
            candidate = if (cut < 0) "root" else candidate.substring(0, cut).trimEnd('_')
            if (candidate.isEmpty()) candidate = "root"
            bundle = all[candidate]
        }
        val defaultType = bundle.defaultType
        var type = keywords["collation"]?.lowercase()
        if (type == null || type == "default") type = defaultType
        var data = bundle.types[type]
        if (data == null && type.length > 6 && type.startsWith("search")) {
            type = "search"
            data = bundle.types[type]
        }
        if (data == null && type != defaultType) {
            type = defaultType
            data = bundle.types[type]
        }
        if (data == null && type != "standard") {
            type = "standard"
            data = bundle.types[type]
        }
        if (data == null || data == "root") return root
        if (data == "missing") throw IllegalStateException("Can't find resource for bundle $candidate, key %%CollationBin")
        tailorings[data]?.let { return it }
        val bytes = source!!.tailoringData(data) ?: throw IllegalStateException("Missing collation tailoring $data")
        val t = CollationTailoring(root.settings)
        CollationDataReader.read(root, bytes, t)
        tailorings[data] = t
        return t
    }

    /** ICU's `CollationLoader.loadRules`: the rule text of [localeID]'s [collationType] collation, for `[import]`. */
    internal fun rules(localeID: String, collationType: String): String {
        val src = source ?: throw UnsupportedOperationException("ICU collation data is not installed")
        val id = localeID.ifEmpty { "root" }
        return src.collationRules(id, collationType)
            ?: throw IllegalArgumentException("no collation rules for $id, type $collationType")
    }

    /** Compiles [rules] over the root collation, like `new RuleBasedCollator(rules)`. */
    internal fun buildFromRules(rules: String): CollationTailoring =
        CollationBuilder(root()) { id, type -> rules(id, type) }.parseAndBuild(rules)

    internal fun root(): CollationTailoring {
        root?.let { return it }
        val s = source ?: throw UnsupportedOperationException(
            "ICU collation data is not installed: add com.oddlyclever.kucene:kucene-analysis-icu-collation and call ICUCollationRootData.install()",
        )
        val t = CollationTailoring(null)
        CollationDataReader.read(null, s.rootData(), t)
        root = t
        return t
    }
}

/**
 * Locale-sensitive string comparison producing sort keys, like ICU's `com.ibm.icu.text.Collator`. Keys are
 * byte-identical to ICU 77's, which Lucene 10.6's `ICUCollationKeyAnalyzer` and `ICUCollationDocValuesField` index.
 */
public abstract class Collator {
    /** The collator's strength: [PRIMARY], [SECONDARY], [TERTIARY], [QUATERNARY] or [IDENTICAL]. */
    public abstract fun getStrength(): Int

    /** Sets the strength. */
    public abstract fun setStrength(newStrength: Int)

    /** The sort key of [source], written into [key] when given, like ICU's `getRawCollationKey`. */
    public abstract fun getRawCollationKey(source: String, key: RawCollationKey? = null): RawCollationKey

    public companion object {
        /** Primary strength: base letters only. */
        public const val PRIMARY: Int = 0

        /** Secondary strength: accents too. */
        public const val SECONDARY: Int = 1

        /** Tertiary strength: case and variants too (the default). */
        public const val TERTIARY: Int = 2

        /** Quaternary strength. */
        public const val QUATERNARY: Int = 3

        /** Identical strength: code point order breaks remaining ties. */
        public const val IDENTICAL: Int = 15

        /** No normalization check. */
        public const val NO_DECOMPOSITION: Int = 16

        /** Canonical-equivalence (FCD) handling. */
        public const val CANONICAL_DECOMPOSITION: Int = 17

        /**
         * The root collator (CLDR root collation order), like `Collator.getInstance(ULocale.ROOT)`.
         *
         * @throws UnsupportedOperationException if no collation data is installed.
         */
        public fun getRootInstance(): RuleBasedCollator = RuleBasedCollator(ICUCollationData.root())

        /**
         * The collator for [locale], an ICU locale ID such as `de`, `sv_SE`, `zh_Hant` or `de@collation=phonebook`,
         * like `Collator.getInstance(new ULocale(locale))`: the locale's tailoring found through ICU's bundle fallback,
         * or the root collator.
         *
         * @throws UnsupportedOperationException if no collation data is installed.
         */
        public fun getInstance(locale: String): RuleBasedCollator = RuleBasedCollator(ICUCollationData.tailoring(locale))
    }
}

/** ICU's `RuleBasedCollator` over installed collation data (sort keys and attributes). */
public class RuleBasedCollator internal constructor(private val tailoring: CollationTailoring) : Collator() {
    /**
     * A collator compiled from ICU collation [rules] over the root collation, like ICU4J's `new RuleBasedCollator(rules)`:
     * `"&a < b"`, settings such as `[strength 2]` or `[reorder Grek Latn]`, and `[import de-u-co-phonebk]`.
     *
     * @throws CollationRuleParseException if the rules are not valid rule syntax.
     * @throws UnsupportedOperationException if collation data is not installed, or the rules ask for something ICU does
     *   not support either.
     */
    public constructor(rules: String) : this(ICUCollationData.buildFromRules(rules))

    /** The tailoring rules this collator was built from; empty for the root collator, like ICU's `getRules()`. */
    public fun getRules(): String = tailoring.rules

    private val data: CollationData = tailoring.data
    private var settings: CollationSettings = tailoring.settings.copy()

    private val defaultSettings: CollationSettings get() = tailoring.settings

    override fun getStrength(): Int = settings.getStrength()

    override fun setStrength(newStrength: Int) {
        if (newStrength == getStrength()) return
        settings = settings.copy().also { it.setStrength(newStrength) }
    }

    /** Sets whether lowercase sorts before uppercase (`setLowerCaseFirst`). */
    public fun setLowerCaseFirst(lowerFirst: Boolean) {
        if (lowerFirst == isLowerCaseFirst()) return
        settings = settings.copy().also { it.setCaseFirst(if (lowerFirst) CollationSettings.CASE_FIRST else 0) }
    }

    /** Sets whether uppercase sorts before lowercase (`setUpperCaseFirst`). */
    public fun setUpperCaseFirst(upperFirst: Boolean) {
        if (upperFirst == isUpperCaseFirst()) return
        settings = settings.copy().also { it.setCaseFirst(if (upperFirst) CollationSettings.CASE_FIRST_AND_UPPER_MASK else 0) }
    }

    public fun isLowerCaseFirst(): Boolean = settings.getCaseFirst() == CollationSettings.CASE_FIRST

    public fun isUpperCaseFirst(): Boolean = settings.getCaseFirst() == CollationSettings.CASE_FIRST_AND_UPPER_MASK

    /** Reverses secondary weights, as French collation does (`setFrenchCollation`). */
    public fun setFrenchCollation(flag: Boolean) {
        if (flag == isFrenchCollation()) return
        settings = settings.copy().also { it.setFlag(CollationSettings.BACKWARD_SECONDARY, flag) }
    }

    public fun isFrenchCollation(): Boolean = settings.getFlag(CollationSettings.BACKWARD_SECONDARY)

    /** Treats spaces, punctuation and symbols as ignorable at the first three levels (`setAlternateHandlingShifted`). */
    public fun setAlternateHandlingShifted(shifted: Boolean) {
        if (shifted == isAlternateHandlingShifted()) return
        settings = settings.copy().also { it.setAlternateHandlingShifted(shifted) }
    }

    public fun isAlternateHandlingShifted(): Boolean = settings.getAlternateHandling()

    /** Adds a separate case level (`setCaseLevel`). */
    public fun setCaseLevel(flag: Boolean) {
        if (flag == isCaseLevel()) return
        settings = settings.copy().also { it.setFlag(CollationSettings.CASE_LEVEL, flag) }
    }

    public fun isCaseLevel(): Boolean = settings.getFlag(CollationSettings.CASE_LEVEL)

    /** Sorts digit sequences by numeric value (`setNumericCollation`). */
    public fun setNumericCollation(flag: Boolean) {
        if (flag == getNumericCollation()) return
        settings = settings.copy().also { it.setFlag(CollationSettings.NUMERIC, flag) }
    }

    public fun getNumericCollation(): Boolean = settings.getFlag(CollationSettings.NUMERIC)

    /**
     * Sets [NO_DECOMPOSITION] or [CANONICAL_DECOMPOSITION] (`setDecomposition`).
     *
     * @throws IllegalArgumentException for any other value.
     */
    public fun setDecomposition(decomposition: Int) {
        val flag = when (decomposition) {
            NO_DECOMPOSITION -> false
            CANONICAL_DECOMPOSITION -> true
            else -> throw IllegalArgumentException("Wrong decomposition mode.")
        }
        if (flag == settings.getFlag(CollationSettings.CHECK_FCD)) return
        settings = settings.copy().also { it.setFlag(CollationSettings.CHECK_FCD, flag) }
    }

    public fun getDecomposition(): Int = if (settings.getFlag(CollationSettings.CHECK_FCD)) CANONICAL_DECOMPOSITION else NO_DECOMPOSITION

    /**
     * Sets the highest group ignorable when alternate handling is shifted: [ReorderCodes.SPACE],
     * [ReorderCodes.PUNCTUATION], [ReorderCodes.SYMBOL], [ReorderCodes.CURRENCY] or [ReorderCodes.DEFAULT].
     *
     * @throws IllegalArgumentException for any other group.
     */
    public fun setMaxVariable(groupIn: Int): RuleBasedCollator {
        var group = groupIn
        val value = when (group) {
            ReorderCodes.DEFAULT -> -1
            in ReorderCodes.FIRST..ReorderCodes.CURRENCY -> group - ReorderCodes.FIRST
            else -> throw IllegalArgumentException("illegal max variable group $group")
        }
        if (value == settings.getMaxVariable()) return this
        if (settings === defaultSettings && value < 0) return this
        if (group == ReorderCodes.DEFAULT) group = ReorderCodes.FIRST + defaultSettings.getMaxVariable()
        val varTop = data.getLastPrimaryForGroup(group)
        settings = settings.copy().also {
            it.setMaxVariable(value, defaultSettings.options)
            it.variableTop = varTop
        }
        return this
    }

    public fun getMaxVariable(): Int = ReorderCodes.FIRST + settings.getMaxVariable()

    /**
     * Reorders scripts and groups, like ICU's `setReorderCodes`.
     *
     * @throws IllegalArgumentException for duplicate or conflicting codes.
     */
    public fun setReorderCodes(vararg order: Int) {
        var length = order.size
        if (length == 1 && order[0] == ReorderCodes.NONE) length = 0
        if (if (length == 0) settings.reorderCodes.isEmpty() else order.contentEquals(settings.reorderCodes)) return
        if (length == 1 && order[0] == ReorderCodes.DEFAULT) {
            if (settings !== defaultSettings) {
                settings = settings.copy().also {
                    it.reorderTable = defaultSettings.reorderTable
                    it.reorderRanges = defaultSettings.reorderRanges
                    it.reorderCodes = defaultSettings.reorderCodes
                    it.minHighNoReorder = defaultSettings.minHighNoReorder
                }
            }
            return
        }
        settings = settings.copy().also { if (length == 0) it.resetReordering() else it.setReordering(data, order.copyOf()) }
    }

    public fun getReorderCodes(): IntArray = settings.reorderCodes.copyOf()

    /** A copy with the same settings. */
    public fun cloneAsThawed(): RuleBasedCollator = RuleBasedCollator(tailoring).also { it.settings = settings }

    override fun getRawCollationKey(source: String, key: RawCollationKey?): RawCollationKey {
        val sink = SortKeySink()
        writeSortKey(source, sink)
        val bytes = sink.toByteArray()
        val k = key ?: RawCollationKey()
        k.bytes = bytes
        k.size = bytes.size
        return k
    }

    private fun writeSortKey(s: CharSequence, sink: SortKeySink) {
        val numeric = settings.isNumeric()
        val iter: CollationIterator = if (settings.dontCheckFCD()) UTF16CollationIterator(data, numeric, s, 0) else FCDUTF16CollationIterator(data, numeric, s, 0)
        CollationKeys.writeSortKeyUpToQuaternary(iter, data.compressibleBytes, settings, sink, Collation.PRIMARY_LEVEL)
        if (settings.getStrength() == IDENTICAL) writeIdenticalLevel(s, sink)
        sink.append(Collation.TERMINATOR_BYTE)
    }

    private fun writeIdenticalLevel(s: CharSequence, sink: SortKeySink) {
        val nfd = com.oddlyclever.kucene.analysis.icu.Normalizer2.NFD
        val nfdQCYesLimit = nfd.spanQuickCheckYes(s)
        sink.append(Collation.LEVEL_SEPARATOR_BYTE)
        var prev = 0
        if (nfdQCYesLimit != 0) prev = BOCSU.writeIdenticalLevelRun(prev, s.subSequence(0, nfdQCYesLimit), sink)
        if (nfdQCYesLimit < s.length) BOCSU.writeIdenticalLevelRun(prev, nfd.normalize(s.subSequence(nfdQCYesLimit, s.length)), sink)
    }
}
