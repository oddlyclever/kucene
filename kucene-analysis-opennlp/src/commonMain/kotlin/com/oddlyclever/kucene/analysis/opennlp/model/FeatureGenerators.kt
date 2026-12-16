package com.oddlyclever.kucene.analysis.opennlp.model

import com.oddlyclever.kucene.analysis.opennlp.internal.MiniXmlParser
import com.oddlyclever.kucene.analysis.opennlp.internal.XmlElement

/**
 * Generates contextual string features for a token position within a sentence, matching
 * `opennlp.tools.util.featuregen.AdaptiveFeatureGenerator`.
 */
public interface AdaptiveFeatureGenerator {
    /** Appends features for [tokens] at [index] given prior predictions [previousOutcomes]. */
    public fun createFeatures(
        features: MutableList<String>,
        tokens: Array<String>,
        index: Int,
        previousOutcomes: Array<String>?,
    )

    /** Updates adaptive state after processing a sentence. */
    public fun updateAdaptiveData(tokens: Array<String>, outcomes: Array<String>) {}

    /** Clears document-scoped adaptive state between documents. */
    public fun clearAdaptiveData() {}
}

internal object FeatureGeneratorUtils {
    private val CAP_PERIOD = Regex("^[A-ZÄÖÜ]\\.$")

    fun tokenFeature(token: String): String {
        val pattern = StringPattern.recognize(token)
        return when {
            pattern.isAllLowerCaseLetter() -> "lc"
            pattern.digits() == 2 -> "2d"
            pattern.digits() == 4 -> "4d"
            pattern.containsDigit() -> when {
                pattern.containsLetters() -> "an"
                pattern.containsHyphen() -> "dd"
                pattern.containsSlash() -> "ds"
                pattern.containsComma() -> "dc"
                pattern.containsPeriod() -> "dp"
                else -> "num"
            }
            pattern.isAllCapitalLetter() -> if (token.length == 1) "sc" else "ac"
            CAP_PERIOD.containsMatchIn(token) -> "cp"
            pattern.isInitialCapitalLetter() -> "ic"
            else -> "other"
        }
    }
}

internal class StringPattern private constructor(
    private val pattern: Int,
    private val digitCount: Int,
) {
    fun isAllLetter(): Boolean = (pattern and ALL_LETTERS) > 0
    fun isInitialCapitalLetter(): Boolean = (pattern and INITAL_CAPITAL_LETTER) > 0
    fun isAllCapitalLetter(): Boolean = (pattern and ALL_CAPITAL_LETTER) > 0
    fun isAllLowerCaseLetter(): Boolean = (pattern and ALL_LOWERCASE_LETTER) > 0
    fun isAllDigit(): Boolean = (pattern and ALL_DIGIT) > 0
    fun digits(): Int = digitCount
    fun containsPeriod(): Boolean = (pattern and CONTAINS_PERIOD) > 0
    fun containsComma(): Boolean = (pattern and CONTAINS_COMMA) > 0
    fun containsSlash(): Boolean = (pattern and CONTAINS_SLASH) > 0
    fun containsDigit(): Boolean = (pattern and CONTAINS_DIGIT) > 0
    fun containsHyphen(): Boolean = (pattern and CONTAINS_HYPHEN) > 0
    fun containsLetters(): Boolean = (pattern and CONTAINS_LETTERS) > 0

    companion object {
        private const val INITAL_CAPITAL_LETTER = 0x1
        private const val ALL_CAPITAL_LETTER = 0x1 shl 1
        private const val ALL_LOWERCASE_LETTER = 0x1 shl 2
        private const val ALL_LETTERS = 0x1 shl 3
        private const val ALL_DIGIT = 0x1 shl 4
        private const val CONTAINS_PERIOD = 0x1 shl 6
        private const val CONTAINS_COMMA = 0x1 shl 7
        private const val CONTAINS_SLASH = 0x1 shl 8
        private const val CONTAINS_DIGIT = 0x1 shl 9
        private const val CONTAINS_HYPHEN = 0x1 shl 10
        private const val CONTAINS_LETTERS = 0x1 shl 11
        private const val CONTAINS_LOWERCASE = 0x1 shl 12

        fun recognize(token: String): StringPattern {
            var pattern = ALL_CAPITAL_LETTER or ALL_LOWERCASE_LETTER or ALL_LETTERS or ALL_DIGIT
            var digits = 0
            for (i in token.indices) {
                val ch = token[i]
                when {
                    ch.isLetter() -> {
                        pattern = pattern or CONTAINS_LETTERS
                        pattern = pattern and ALL_DIGIT.inv()
                        if (ch.isUpperCase()) {
                            if (i == 0) pattern = pattern or INITAL_CAPITAL_LETTER
                            pattern = pattern and ALL_LOWERCASE_LETTER.inv()
                        } else {
                            pattern = pattern and ALL_CAPITAL_LETTER.inv()
                        }
                    }
                    else -> {
                        pattern = pattern and (ALL_LETTERS or ALL_CAPITAL_LETTER or ALL_LOWERCASE_LETTER).inv()
                        if (ch.isDigit()) {
                            pattern = pattern or CONTAINS_DIGIT
                            digits++
                        } else {
                            pattern = pattern and ALL_DIGIT.inv()
                        }
                        when (ch) {
                            ',' -> pattern = pattern or CONTAINS_COMMA
                            '.' -> pattern = pattern or CONTAINS_PERIOD
                            '/' -> pattern = pattern or CONTAINS_SLASH
                            '-' -> pattern = pattern or CONTAINS_HYPHEN
                        }
                    }
                }
            }
            return StringPattern(pattern, digits)
        }
    }
}

internal class AggregatedFeatureGenerator(
    private val generators: List<AdaptiveFeatureGenerator>,
) : AdaptiveFeatureGenerator {
    override fun createFeatures(
        features: MutableList<String>,
        tokens: Array<String>,
        index: Int,
        previousOutcomes: Array<String>?,
    ) {
        for (gen in generators) {
            gen.createFeatures(features, tokens, index, previousOutcomes)
        }
    }

    override fun updateAdaptiveData(tokens: Array<String>, outcomes: Array<String>) {
        for (gen in generators) gen.updateAdaptiveData(tokens, outcomes)
    }

    override fun clearAdaptiveData() {
        for (gen in generators) gen.clearAdaptiveData()
    }
}

internal class CachedFeatureGenerator(
    private val generator: AdaptiveFeatureGenerator,
) : AdaptiveFeatureGenerator {
    private var prevTokens: Array<String>? = null
    private var contextsCache: Array<MutableList<String>?>? = null

    override fun createFeatures(
        features: MutableList<String>,
        tokens: Array<String>,
        index: Int,
        previousOutcomes: Array<String>?,
    ) {
        val cache = if (prevTokens != null && prevTokens!!.contentEquals(tokens)) {
            contextsCache!!
        } else {
            prevTokens = tokens.copyOf()
            Array<MutableList<String>?>(tokens.size) { null }.also { contextsCache = it }
        }
        val cached = cache[index]
        if (cached != null) {
            features.addAll(cached)
        } else {
            val fresh = ArrayList<String>()
            generator.createFeatures(fresh, tokens, index, previousOutcomes)
            cache[index] = fresh
            features.addAll(fresh)
        }
    }

    override fun updateAdaptiveData(tokens: Array<String>, outcomes: Array<String>) =
        generator.updateAdaptiveData(tokens, outcomes)

    override fun clearAdaptiveData() {
        prevTokens = null
        contextsCache = null
        generator.clearAdaptiveData()
    }
}

internal class WindowFeatureGenerator(
    private val generator: AdaptiveFeatureGenerator,
    private val prevWindowSize: Int = 5,
    private val nextWindowSize: Int = 5,
) : AdaptiveFeatureGenerator {
    override fun createFeatures(
        features: MutableList<String>,
        tokens: Array<String>,
        index: Int,
        previousOutcomes: Array<String>?,
    ) {
        generator.createFeatures(features, tokens, index, previousOutcomes)
        val tmp = ArrayList<String>()
        for (i in 1..prevWindowSize) {
            if (index - i >= 0) {
                tmp.clear()
                generator.createFeatures(tmp, tokens, index - i, previousOutcomes)
                for (f in tmp) features.add("p$i$f")
            }
        }
        for (i in 1..nextWindowSize) {
            if (index + i < tokens.size) {
                tmp.clear()
                generator.createFeatures(tmp, tokens, index + i, previousOutcomes)
                for (f in tmp) features.add("n$i$f")
            }
        }
    }

    override fun updateAdaptiveData(tokens: Array<String>, outcomes: Array<String>) =
        generator.updateAdaptiveData(tokens, outcomes)

    override fun clearAdaptiveData() = generator.clearAdaptiveData()
}

internal class TokenFeatureGenerator(private val lowercase: Boolean = true) : AdaptiveFeatureGenerator {
    override fun createFeatures(
        features: MutableList<String>,
        tokens: Array<String>,
        index: Int,
        previousOutcomes: Array<String>?,
    ) {
        val word = if (lowercase) tokens[index].lowercase() else tokens[index]
        features.add("w=$word")
    }
}

internal class TokenClassFeatureGenerator(
    private val generateWordAndClassFeature: Boolean = true,
) : AdaptiveFeatureGenerator {
    override fun createFeatures(
        features: MutableList<String>,
        tokens: Array<String>,
        index: Int,
        previousOutcomes: Array<String>?,
    ) {
        val word = tokens[index]
        val wordClass = FeatureGeneratorUtils.tokenFeature(word)
        features.add("wc=$wordClass")
        if (generateWordAndClassFeature) {
            features.add("w&c=${word.lowercase()},$wordClass")
        }
    }
}

internal class DefinitionFeatureGenerator : AdaptiveFeatureGenerator {
    override fun createFeatures(
        features: MutableList<String>,
        tokens: Array<String>,
        index: Int,
        previousOutcomes: Array<String>?,
    ) {
        features.add("def")
    }
}

internal class PreviousMapFeatureGenerator : AdaptiveFeatureGenerator {
    private val previousMap = HashMap<String, String>()

    override fun createFeatures(
        features: MutableList<String>,
        tokens: Array<String>,
        index: Int,
        previousOutcomes: Array<String>?,
    ) {
        features.add("pd=${previousMap[tokens[index]]}")
    }

    override fun updateAdaptiveData(tokens: Array<String>, outcomes: Array<String>) {
        for (i in tokens.indices) {
            previousMap[tokens[i]] = outcomes[i]
        }
    }

    override fun clearAdaptiveData() {
        previousMap.clear()
    }
}

internal class BigramNameFeatureGenerator : AdaptiveFeatureGenerator {
    override fun createFeatures(
        features: MutableList<String>,
        tokens: Array<String>,
        index: Int,
        previousOutcomes: Array<String>?,
    ) {
        val wc = FeatureGeneratorUtils.tokenFeature(tokens[index])
        if (index > 0) {
            features.add("pw,w=${tokens[index - 1]},${tokens[index]}")
            val pwc = FeatureGeneratorUtils.tokenFeature(tokens[index - 1])
            features.add("pwc,wc=$pwc,$wc")
        }
        if (index + 1 < tokens.size) {
            features.add("w,nw=${tokens[index]},${tokens[index + 1]}")
            val nwc = FeatureGeneratorUtils.tokenFeature(tokens[index + 1])
            features.add("wc,nc=$wc,$nwc")
        }
    }
}

internal class SentenceFeatureGenerator(
    private val isGenerateFirstWordFeature: Boolean = true,
    private val isGenerateLastWordFeature: Boolean = true,
) : AdaptiveFeatureGenerator {
    override fun createFeatures(
        features: MutableList<String>,
        tokens: Array<String>,
        index: Int,
        previousOutcomes: Array<String>?,
    ) {
        if (isGenerateFirstWordFeature && index == 0) {
            features.add("S=begin")
        }
        if (isGenerateLastWordFeature && index == tokens.size - 1) {
            features.add("S=end")
        }
    }
}

internal class PosTaggerFeatureGenerator : AdaptiveFeatureGenerator {
    override fun createFeatures(
        features: MutableList<String>,
        tokens: Array<String>,
        index: Int,
        previousOutcomes: Array<String>?,
    ) {
        if (previousOutcomes != null && index - 1 >= 0 && index - 1 < previousOutcomes.size) {
            val prevTag = previousOutcomes[index - 1]
            features.add("t=$prevTag")
            if (index - 2 >= 0) {
                features.add("t2=${previousOutcomes[index - 2]},$prevTag")
            }
        }
    }
}

internal class PrefixFeatureGenerator(private val prefixLength: Int = 4) : AdaptiveFeatureGenerator {
    override fun createFeatures(
        features: MutableList<String>,
        tokens: Array<String>,
        index: Int,
        previousOutcomes: Array<String>?,
    ) {
        val word = tokens[index]
        val n = minOf(prefixLength, word.length)
        for (i in 0 until n) {
            features.add("pre=${word.substring(0, i + 1)}")
        }
    }
}

internal class SuffixFeatureGenerator(private val suffixLength: Int = 4) : AdaptiveFeatureGenerator {
    override fun createFeatures(
        features: MutableList<String>,
        tokens: Array<String>,
        index: Int,
        previousOutcomes: Array<String>?,
    ) {
        val word = tokens[index]
        val n = minOf(suffixLength, word.length)
        for (i in 0 until n) {
            features.add("suf=${word.substring(word.length - i - 1)}")
        }
    }
}

internal class CharacterNgramFeatureGenerator(
    private val minLength: Int = 2,
    private val maxLength: Int = 5,
) : AdaptiveFeatureGenerator {
    override fun createFeatures(
        features: MutableList<String>,
        tokens: Array<String>,
        index: Int,
        previousOutcomes: Array<String>?,
    ) {
        val word = tokens[index]
        for (len in minLength..maxLength) {
            if (len <= word.length) {
                for (start in 0..word.length - len) {
                    features.add("ng=${word.substring(start, start + len)}")
                }
            }
        }
    }
}

internal class TokenPatternFeatureGenerator : AdaptiveFeatureGenerator {
    private val tokenizerRegex = Regex("[A-Za-z0-9]+|[^A-Za-z0-9\\s]+")

    override fun createFeatures(
        features: MutableList<String>,
        tokens: Array<String>,
        index: Int,
        previousOutcomes: Array<String>?,
    ) {
        val word = tokens[index]
        val parts = tokenizerRegex.findAll(word).map { it.value }.toList()
        if (parts.size > 1) {
            features.add("st=${parts.first()}")
            features.add("et=${parts.last()}")
            val sb = StringBuilder()
            for (p in parts) {
                sb.append(
                    when {
                        p.all { it.isDigit() } -> 'd'
                        p.all { it.isLetter() } -> 'a'
                        else -> p
                    },
                )
            }
            features.add("pt=$sb")
        }
    }
}

/**
 * Parses OpenNLP XML `generator.featuregen` documents into pure-Kotlin [AdaptiveFeatureGenerator]
 * chains without JVM reflection (per ADR-0010).
 */
internal object FeatureGeneratorXmlFactory {
    fun createFromXml(xmlBytes: ByteArray): AdaptiveFeatureGenerator {
        val root = MiniXmlParser.parse(xmlBytes.decodeToString())
        val gens = root.children
            .filter { it.name == "generator" || it.name == "featureGenerators" }
            .map { buildNode(it) }
        val agg: AdaptiveFeatureGenerator = if (gens.size == 1) gens[0] else AggregatedFeatureGenerator(gens)
        return if (root.attributes["cache"] == "true") CachedFeatureGenerator(agg) else agg
    }

    private fun buildNode(el: XmlElement): AdaptiveFeatureGenerator {
        if (el.name == "featureGenerators") {
            val children = el.children.filter { it.name == "generator" || it.name == "featureGenerators" }.map { buildNode(it) }
            val agg: AdaptiveFeatureGenerator = if (children.size == 1) children[0] else AggregatedFeatureGenerator(children)
            return if (el.attributes["cache"] == "true") CachedFeatureGenerator(agg) else agg
        }
        val cls = el.attributes["class"]
            ?: throw IllegalArgumentException("Missing 'class' attribute on <generator> in featuregen XML")
        val simpleName = cls.substringAfterLast('.')
        return when (simpleName) {
            "WindowFeatureGeneratorFactory" -> {
                val prevLen = intParam(el, "prevLength", 5)
                val nextLen = intParam(el, "nextLength", 5)
                val nested = el.children.filter { it.name == "generator" }.map { buildNode(it) }
                require(nested.isNotEmpty()) { "WindowFeatureGeneratorFactory requires a child <generator>" }
                val inner = if (nested.size == 1) nested[0] else AggregatedFeatureGenerator(nested)
                WindowFeatureGenerator(inner, prevLen, nextLen)
            }
            "AggregatedFeatureGeneratorFactory" -> {
                val nested = el.children.filter { it.name == "generator" }.map { buildNode(it) }
                AggregatedFeatureGenerator(nested)
            }
            "CachedFeatureGeneratorFactory" -> {
                val nested = el.children.filter { it.name == "generator" }.map { buildNode(it) }
                val inner = if (nested.size == 1) nested[0] else AggregatedFeatureGenerator(nested)
                CachedFeatureGenerator(inner)
            }
            "TokenFeatureGeneratorFactory" -> TokenFeatureGenerator(boolParam(el, "lowercase", true))
            "TokenClassFeatureGeneratorFactory" -> TokenClassFeatureGenerator(boolParam(el, "wordAndClass", true))
            "DefinitionFeatureGeneratorFactory",
            "OutcomePriorFeatureGeneratorFactory",
            -> DefinitionFeatureGenerator()
            "PreviousMapFeatureGeneratorFactory" -> PreviousMapFeatureGenerator()
            "BigramNameFeatureGeneratorFactory" -> BigramNameFeatureGenerator()
            "SentenceFeatureGeneratorFactory" -> SentenceFeatureGenerator(
                boolParam(el, "begin", true),
                boolParam(el, "end", true),
            )
            "PosTaggerFeatureGeneratorFactory" -> PosTaggerFeatureGenerator()
            "PrefixFeatureGeneratorFactory" -> PrefixFeatureGenerator(intParam(el, "prefixLength", 4))
            "SuffixFeatureGeneratorFactory" -> SuffixFeatureGenerator(intParam(el, "suffixLength", 4))
            "CharacterNgramFeatureGeneratorFactory" -> CharacterNgramFeatureGenerator(
                intParam(el, "minLength", 2),
                intParam(el, "maxLength", 5),
            )
            "TokenPatternFeatureGeneratorFactory" -> TokenPatternFeatureGenerator()
            else -> throw IllegalArgumentException(
                "Unsupported OpenNLP feature generator class '$cls' in commonMain (ADR-0010)",
            )
        }
    }

    private fun intParam(el: XmlElement, name: String, defaultValue: Int): Int {
        val child = el.children.firstOrNull { it.name == "int" && it.attributes["name"] == name }
        return child?.text?.toIntOrNull() ?: defaultValue
    }

    private fun boolParam(el: XmlElement, name: String, defaultValue: Boolean): Boolean {
        val child = el.children.firstOrNull { it.name == "bool" && it.attributes["name"] == name }
        return when (child?.text?.lowercase()) {
            "true" -> true
            "false" -> false
            else -> defaultValue
        }
    }
}
