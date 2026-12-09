package com.oddlyclever.kucene.analysis

/**
 * Factory creating [PhoneticFilter] instances for any built-in [PhoneticEncoder], matching Apache
 * Lucene's `org.apache.lucene.analysis.phonetic.PhoneticFilterFactory`.
 */
public class PhoneticFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    private val encoderName: String?
    private val inject: Boolean
    private val maxCodeLength: Int?
    private var encoder: PhoneticEncoder? = null

    init {
        val remaining = args.toMutableMap()
        encoderName = remaining.remove(ENCODER)
        inject = remaining.remove(INJECT)?.lowercase()?.let { raw ->
            when (raw) {
                "true" -> true
                "false" -> false
                else -> throw IllegalArgumentException("Invalid boolean '$INJECT': $raw")
            }
        } ?: true
        val rawMaxLen = remaining.remove(MAX_CODE_LENGTH)
        maxCodeLength = if (rawMaxLen != null) {
            val parsed = rawMaxLen.toIntOrNull()
                ?: throw IllegalArgumentException("Invalid integer '$MAX_CODE_LENGTH': $rawMaxLen")
            require(parsed > 0) { "maxCodeLength must be positive: $parsed" }
            parsed
        } else {
            null
        }
        require(encoderName != null) { "Missing required parameter '$ENCODER'" }
        require(remaining.isEmpty()) { "Unknown parameters: $remaining" }
        encoder = resolveEncoder(encoderName, maxCodeLength)
    }

    /** Explicitly resolves or reloads the [PhoneticEncoder] from [encoderName]. */
    public fun inform() {
        val name = encoderName ?: throw IllegalArgumentException("Missing required parameter '$ENCODER'")
        encoder = resolveEncoder(name, maxCodeLength)
    }

    /** Returns the resolved [PhoneticEncoder]. */
    public fun getEncoder(): PhoneticEncoder =
        encoder ?: resolveEncoder(encoderName!!, maxCodeLength).also { encoder = it }

    /** Creates a [PhoneticFilter] configured with the factory encoder and [inject] setting. */
    public fun create(): PhoneticFilter = PhoneticFilter(getEncoder(), inject)

    private fun resolveEncoder(name: String, maxLen: Int?): PhoneticEncoder {
        return when (name.trim().lowercase()) {
            "doublemetaphone" -> DoubleMetaphone(maxCodeLen = maxLen ?: 4)
            "metaphone" -> Metaphone(maxCodeLen = maxLen ?: 4)
            "soundex" -> Soundex()
            "refinedsoundex" -> RefinedSoundex()
            "caverphone", "caverphone2" -> Caverphone2()
            "caverphone1" -> Caverphone1()
            "colognephonetic" -> ColognePhonetic()
            "nysiis" -> Nysiis()
            "matchratingapproach", "matchratingapproachencoder" -> MatchRatingApproachEncoder()
            "daitchmokotoffsoundex" -> PhoneticEncoder { input -> DaitchMokotoffSoundex().soundex(input) }
            else -> throw IllegalArgumentException("Unknown phonetic encoder '$name'")
        }
    }

    public companion object {
        /** Factory SPI name (`"phonetic"`). */
        public const val NAME: String = "phonetic"

        /** Parameter name selecting the encoder algorithm (`"encoder"`). */
        public const val ENCODER: String = "encoder"

        /** Parameter name controlling original token preservation (`"inject"`). */
        public const val INJECT: String = "inject"

        /** Parameter name bounding code length (`"maxCodeLength"`). */
        public const val MAX_CODE_LENGTH: String = "maxCodeLength"
    }
}

/**
 * Factory creating [DoubleMetaphoneFilter] instances, matching Apache Lucene's
 * `org.apache.lucene.analysis.phonetic.DoubleMetaphoneFilterFactory`.
 */
public class DoubleMetaphoneFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    private val inject: Boolean
    private val maxCodeLength: Int

    init {
        val remaining = args.toMutableMap()
        inject = remaining.remove(INJECT)?.lowercase()?.let { raw ->
            when (raw) {
                "true" -> true
                "false" -> false
                else -> throw IllegalArgumentException("Invalid boolean '$INJECT': $raw")
            }
        } ?: true
        maxCodeLength = remaining.remove(MAX_CODE_LENGTH)?.let { raw ->
            val parsed = raw.toIntOrNull()
                ?: throw IllegalArgumentException("Invalid integer '$MAX_CODE_LENGTH': $raw")
            require(parsed >= 1) { "maxCodeLength must be >= 1, got $parsed" }
            parsed
        } ?: DEFAULT_MAX_CODE_LENGTH
        require(remaining.isEmpty()) { "Unknown parameters: $remaining" }
    }

    /** Creates a [DoubleMetaphoneFilter] with the configured [maxCodeLength] and [inject]. */
    public fun create(): DoubleMetaphoneFilter = DoubleMetaphoneFilter(maxCodeLength = maxCodeLength, inject = inject)

    public companion object {
        /** Factory SPI name (`"doubleMetaphone"`). */
        public const val NAME: String = "doubleMetaphone"

        /** Parameter name controlling original token injection (`"inject"`). */
        public const val INJECT: String = "inject"

        /** Parameter name setting maximum Double Metaphone code length (`"maxCodeLength"`). */
        public const val MAX_CODE_LENGTH: String = "maxCodeLength"

        /** Default maximum code length (`4`). */
        public const val DEFAULT_MAX_CODE_LENGTH: Int = 4
    }
}

/**
 * Factory creating [BeiderMorseFilter] instances, matching Apache Lucene's
 * `org.apache.lucene.analysis.phonetic.BeiderMorseFilterFactory`.
 */
public class BeiderMorseFilterFactory(
    args: Map<String, String> = emptyMap(),
    private val engineProvider: ((nameType: String, ruleType: String, concat: Boolean) -> BeiderMorseEngine)? = null,
) {
    /** Configured Beider-Morse name type (`ASHKENAZI`, `GENERIC`, or `SEPHARDIC`). */
    public val nameType: String

    /** Configured Beider-Morse rule type (`APPROX` or `EXACT`). */
    public val ruleType: String

    /** Whether multi-word names are concatenated prior to phonetic encoding. */
    public val concat: Boolean

    /** Optional explicit language restriction set. */
    public val languageSet: Set<String>?

    init {
        val remaining = args.toMutableMap()
        nameType = (remaining.remove("nameType") ?: "GENERIC").uppercase()
        require(nameType in VALID_NAME_TYPES) { "Invalid Beider-Morse nameType: $nameType" }
        ruleType = (remaining.remove("ruleType") ?: "APPROX").uppercase()
        require(ruleType in VALID_RULE_TYPES) { "Invalid Beider-Morse ruleType: $ruleType" }
        concat = remaining.remove("concat")?.lowercase()?.let { raw ->
            when (raw) {
                "true" -> true
                "false" -> false
                else -> throw IllegalArgumentException("Invalid boolean 'concat': $raw")
            }
        } ?: true
        languageSet = remaining.remove("languageSet")
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            ?.takeIf { it.isNotEmpty() }
        require(remaining.isEmpty()) { "Unknown parameters: $remaining" }
    }

    /** Creates a [BeiderMorseFilter] backed by [engine] or [engineProvider]. */
    public fun create(engine: BeiderMorseEngine? = null): BeiderMorseFilter {
        val resolved = engine
            ?: engineProvider?.invoke(nameType, ruleType, concat)
            ?: throw IllegalStateException("BeiderMorseFilterFactory requires a BeiderMorseEngine")
        return BeiderMorseFilter(resolved, languageSet)
    }

    public companion object {
        /** Factory SPI name (`"beiderMorse"`). */
        public const val NAME: String = "beiderMorse"

        private val VALID_NAME_TYPES = setOf("ASHKENAZI", "GENERIC", "SEPHARDIC")
        private val VALID_RULE_TYPES = setOf("APPROX", "EXACT")
    }
}

/**
 * Factory creating [DaitchMokotoffSoundexFilter] instances, matching Apache Lucene's
 * `org.apache.lucene.analysis.phonetic.DaitchMokotoffSoundexFilterFactory`.
 */
public class DaitchMokotoffSoundexFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    private val inject: Boolean

    init {
        val remaining = args.toMutableMap()
        inject = remaining.remove(INJECT)?.lowercase()?.let { raw ->
            when (raw) {
                "true" -> true
                "false" -> false
                else -> throw IllegalArgumentException("Invalid boolean '$INJECT': $raw")
            }
        } ?: true
        require(remaining.isEmpty()) { "Unknown parameters: $remaining" }
    }

    /** Creates a [DaitchMokotoffSoundexFilter] configured with [inject]. */
    public fun create(): DaitchMokotoffSoundexFilter = DaitchMokotoffSoundexFilter(inject)

    public companion object {
        /** Factory SPI name (`"daitchMokotoffSoundex"`). */
        public const val NAME: String = "daitchMokotoffSoundex"

        /** Parameter name controlling original token injection (`"inject"`). */
        public const val INJECT: String = "inject"
    }
}
