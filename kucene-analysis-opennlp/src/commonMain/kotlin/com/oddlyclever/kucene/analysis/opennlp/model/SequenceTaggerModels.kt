package com.oddlyclever.kucene.analysis.opennlp.model

import com.oddlyclever.kucene.analysis.opennlp.internal.MiniXmlParser

/** POS tagset convention, matching `opennlp.tools.postag.POSTagFormat`. */
public enum class POSTagFormat {
    /** Penn Treebank tagset (used by Apache Lucene's `NLPPOSTaggerOp`). */
    PENN,

    /** Universal Dependencies tagset. */
    UD,

    /** Custom or model-native tagset. */
    CUSTOM,
}

/** Optional word-to-allowed-POS-tags dictionary extracted from `<tagdict>` XML. */
public class POSDictionary private constructor(
    private val map: Map<String, Array<String>>,
    private val caseSensitive: Boolean,
) {
    /** Returns valid POS tags registered for [word], or `null` if unknown. */
    public fun getTags(word: String): Array<String>? =
        map[if (caseSensitive) word else word.lowercase()]

    internal companion object {
        fun parseXmlOrNull(bytes: ByteArray?): POSDictionary? {
            if (bytes == null) return null
            val root = MiniXmlParser.parse(bytes.decodeToString())
            val caseSensitive = root.attributes["case_sensitive"]?.toBooleanStrictOrNull() ?: true
            val map = HashMap<String, Array<String>>()
            for (entryEl in root.children) {
                if (entryEl.name == "entry") {
                    val tags = entryEl.attributes["tags"]?.split(' ')?.filter { it.isNotEmpty() }?.toTypedArray()
                        ?: continue
                    val token = entryEl.children.firstOrNull { it.name == "token" }?.text ?: entryEl.text
                    if (token.isNotEmpty()) {
                        val key = if (caseSensitive) token else token.lowercase()
                        map[key] = tags
                    }
                }
            }
            return POSDictionary(map, caseSensitive)
        }
    }
}

/**
 * OpenNLP Part-of-Speech tagging binary model (`.bin`), matching `opennlp.tools.postag.POSModel`.
 */
public class POSModel internal constructor(
    internal val maxentModel: MaxentModel,
    internal val featureGenerator: AdaptiveFeatureGenerator?,
    internal val tagDictionary: POSDictionary?,
    internal val beamSize: Int,
    /** Language code recorded in `manifest.properties`. */
    public val language: String,
    /** Raw `manifest.properties` entries from the `.bin` archive. */
    public val manifest: Map<String, String>,
) {
    /** Loads a [POSModel] from raw OpenNLP `.bin` ZIP bytes. */
    public constructor(bytes: ByteArray) : this(OpenNLPModelReader.readArchive(bytes))

    private constructor(archive: ParsedArchive) : this(
        maxentModel = archive.modelEntry("pos.model"),
        featureGenerator = archive.entries["generator.featuregen"]?.let { FeatureGeneratorXmlFactory.createFromXml(it) },
        tagDictionary = POSDictionary.parseXmlOrNull(archive.entries["tags.tagdict"]),
        beamSize = archive.manifestInt("BeamSize", 3),
        language = archive.manifest["Language"] ?: "en",
        manifest = archive.manifest,
    ) {
        val factoryName = manifest["factory"]
        if (factoryName != null && factoryName != "opennlp.tools.postag.POSTaggerFactory") {
            throw IllegalArgumentException(
                "Unsupported POSModel factory '$factoryName' in commonMain (ADR-0010)",
            )
        }
    }
}

/**
 * Maximum-entropy / Perceptron beam-search POS tagger, matching `opennlp.tools.postag.POSTaggerME`.
 */
public class POSTaggerME(
    private val model: POSModel,
    /** Requested tag format (preserved for Lucene compatibility). */
    public val tagFormat: POSTagFormat = POSTagFormat.CUSTOM,
) {
    private val beamSearch = BeamSearch<String>(model.beamSize, model.maxentModel)
    private val featureGen: AdaptiveFeatureGenerator =
        model.featureGenerator ?: defaultPosFeatureGenerator()

    private val validator: SequenceValidator<String>? = model.tagDictionary?.let { dict ->
        SequenceValidator { i, inputSequence, _, outcome ->
            val tags = dict.getTags(inputSequence[i])
            tags == null || outcome in tags
        }
    }

    /** Assigns one POS tag to each token in [sentence]. */
    public fun tag(sentence: Array<String>): Array<String> {
        if (sentence.isEmpty()) return emptyArray()
        val seq = beamSearch.bestSequence(sentence, null, ::getContext, validator)
        return seq.getOutcomes().toTypedArray()
    }

    /** Convenience overload tagging a list of [sentence] tokens. */
    public fun tag(sentence: List<String>): List<String> = tag(sentence.toTypedArray()).toList()

    private fun getContext(
        index: Int,
        tokens: Array<String>,
        priorDecisions: Array<String>,
        additionalContext: Array<Any?>?,
    ): Array<String> {
        val feats = ArrayList<String>(24)
        featureGen.createFeatures(feats, tokens, index, priorDecisions)
        return feats.toTypedArray()
    }

    private companion object {
        fun defaultPosFeatureGenerator(): AdaptiveFeatureGenerator = CachedFeatureGenerator(
            AggregatedFeatureGenerator(
                listOf(
                    DefinitionFeatureGenerator(),
                    SuffixFeatureGenerator(),
                    PrefixFeatureGenerator(),
                    WindowFeatureGenerator(TokenFeatureGenerator(), 2, 2),
                    WindowFeatureGenerator(SentenceFeatureGenerator(isGenerateFirstWordFeature = true, isGenerateLastWordFeature = false), 2, 2),
                    TokenClassFeatureGenerator(),
                    PosTaggerFeatureGenerator(),
                ),
            ),
        )
    }
}

/**
 * OpenNLP phrase chunking binary model (`.bin`), matching `opennlp.tools.chunker.ChunkerModel`.
 */
public class ChunkerModel internal constructor(
    internal val maxentModel: MaxentModel,
    internal val beamSize: Int,
    /** Language code recorded in `manifest.properties`. */
    public val language: String,
    /** Raw `manifest.properties` entries from the `.bin` archive. */
    public val manifest: Map<String, String>,
) {
    /** Loads a [ChunkerModel] from raw OpenNLP `.bin` ZIP bytes. */
    public constructor(bytes: ByteArray) : this(OpenNLPModelReader.readArchive(bytes))

    private constructor(archive: ParsedArchive) : this(
        maxentModel = archive.modelEntry("chunker.model"),
        beamSize = archive.manifestInt("BeamSize", 10),
        language = archive.manifest["Language"] ?: "en",
        manifest = archive.manifest,
    ) {
        val factoryName = manifest["factory"]
        if (factoryName != null && factoryName != "opennlp.tools.chunker.ChunkerFactory") {
            throw IllegalArgumentException(
                "Unsupported ChunkerModel factory '$factoryName' in commonMain (ADR-0010)",
            )
        }
    }
}

/**
 * Sequence-based phrase chunker, matching `opennlp.tools.chunker.ChunkerME`.
 */
public class ChunkerME(
    private val model: ChunkerModel,
) {
    private val beamSearch = BeamSearch<Pair<String, String>>(model.beamSize, model.maxentModel)
    private var bestSequence: Sequence? = null

    private val validator = SequenceValidator<Pair<String, String>> { i, _, outcomesSequence, outcome ->
        if (!outcome.startsWith("I-")) return@SequenceValidator true
        if (i == 0) return@SequenceValidator false
        val prev = outcomesSequence[i - 1]
        if (prev == "O") return@SequenceValidator false
        val prevType = if (prev.length > 2) prev.substring(2) else prev
        val curType = outcome.substring(2)
        prevType == curType
    }

    /** Assigns chunk tags (e.g., `B-NP`, `I-NP`, `B-VP`, `O`) to [toks] with POS tags [tags]. */
    public fun chunk(toks: Array<String>, tags: Array<String>): Array<String> {
        require(toks.size == tags.size) {
            "Token count (${toks.size}) must equal POS tag count (${tags.size})"
        }
        if (toks.isEmpty()) {
            bestSequence = Sequence()
            return emptyArray()
        }
        val paired = Array(toks.size) { i -> toks[i] to tags[i] }
        val seq = beamSearch.bestSequence(paired, null, ::getContext, validator)
        bestSequence = seq
        return seq.getOutcomes().toTypedArray()
    }

    /** Populates [probs] with per-token confidence scores from the latest [chunk] call. */
    public fun probs(probs: DoubleArray) {
        val seq = bestSequence ?: return
        val seqProbs = seq.getProbsList()
        for (i in 0 until minOf(probs.size, seqProbs.size)) {
            probs[i] = seqProbs[i]
        }
    }

    /** Returns a copy of per-token probabilities from the latest [chunk] call. */
    public fun probs(): DoubleArray = bestSequence?.getProbs() ?: DoubleArray(0)

    private fun getContext(
        i: Int,
        sequence: Array<Pair<String, String>>,
        priorDecisions: Array<String>,
        additionalContext: Array<Any?>?,
    ): Array<String> {
        fun wordAt(idx: Int): String = if (idx in sequence.indices) sequence[idx].first else "w_bos"
        fun tagAt(idx: Int): String = if (idx in sequence.indices) sequence[idx].second else "t_bos"
        fun predAt(idx: Int): String = if (idx in priorDecisions.indices) priorDecisions[idx] else "p_bos"

        val w_2 = if (i - 2 >= 0) sequence[i - 2].first else "*bos*"
        val w_1 = if (i - 1 >= 0) sequence[i - 1].first else "*bos*"
        val w0 = sequence[i].first
        val w1 = if (i + 1 < sequence.size) sequence[i + 1].first else "*eos*"
        val w2 = if (i + 2 < sequence.size) sequence[i + 2].first else "*eos*"

        val t_2 = if (i - 2 >= 0) sequence[i - 2].second else "*bos*"
        val t_1 = if (i - 1 >= 0) sequence[i - 1].second else "*bos*"
        val t0 = sequence[i].second
        val t1 = if (i + 1 < sequence.size) sequence[i + 1].second else "*eos*"
        val t2 = if (i + 2 < sequence.size) sequence[i + 2].second else "*eos*"

        val p_2 = if (i - 2 >= 0) priorDecisions[i - 2] else "*bos*"
        val p_1 = if (i - 1 >= 0) priorDecisions[i - 1] else "*bos*"

        val w0f = "w0=$w0"
        val w_1f = "w_1=$w_1"
        val w1f = "w1=$w1"
        val t_2f = "t_2=$t_2"
        val t_1f = "t_1=$t_1"
        val t0f = "t0=$t0"
        val t1f = "t1=$t1"
        val t2f = "t2=$t2"
        val p_2f = "p_2=$p_2"
        val p_1f = "p_1=$p_1"

        return arrayOf(
            // Words
            "w_2=$w_2",
            w_1f,
            w0f,
            w1f,
            "w2=$w2",
            "$w_1f$w0f",
            "$w0f$w1f",
            // Tags
            t_2f,
            t_1f,
            t0f,
            t1f,
            t2f,
            "$t_2f$t_1f",
            "$t_1f$t0f",
            "$t0f$t1f",
            "$t1f$t2f",
            "$t_2f$t_1f$t0f",
            "$t_1f$t0f$t1f",
            "$t0f$t1f$t2f",
            // Prior chunk predictions
            p_2f,
            p_1f,
            "$p_2f$p_1f",
            "$p_1f$t_2f",
            "$p_1f$t_1f",
            "$p_1f$t0f",
            "$p_1f$t1f",
            "$p_1f$t2f",
            "${p_1f}w_2=$w_2",
            "$p_1f$w_1f",
            "$p_1f$w0f",
            "$p_1f$w1f",
            "${p_1f}w2=$w2",
            "$p_1f$t_2f$t_1f",
            "$p_1f$t_1f$t0f",
            "$p_1f$t0f$t1f",
            "$p_1f$t1f$t2f",
            "$p_1f$t_2f$t_1f$t0f",
            "$p_1f$t_1f$t0f$t1f",
            "$p_1f$t0f$t1f$t2f",
        )
    }
}

/**
 * Dictionary-backed lemmatizer mapping `(word, postag)` pairs loaded from tab-separated lines
 * `word\tpostag\tlemma`, matching `opennlp.tools.lemmatizer.DictionaryLemmatizer`.
 */
public class DictionaryLemmatizer(dictBytes: ByteArray) {
    private val dictMap: HashMap<Pair<String, String>, String> = HashMap()

    init {
        val text = dictBytes.decodeToString()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val parts = line.split('\t')
            if (parts.size >= 3) {
                dictMap[parts[0] to parts[1]] = parts[2]
            }
        }
    }

    /**
     * Returns an array of lemmas aligned with [tokens] and [postags], yielding `"O"` for any
     * out-of-vocabulary entry.
     */
    public fun lemmatize(tokens: Array<String>, postags: Array<String>): Array<String> {
        require(tokens.size == postags.size) {
            "Token count (${tokens.size}) must equal POS tag count (${postags.size})"
        }
        return Array(tokens.size) { i ->
            val keyExact = tokens[i] to postags[i]
            dictMap[keyExact] ?: dictMap[tokens[i].lowercase() to postags[i]] ?: "O"
        }
    }
}

/**
 * OpenNLP statistical lemmatizer binary model (`.bin`), matching `opennlp.tools.lemmatizer.LemmatizerModel`.
 */
public class LemmatizerModel internal constructor(
    internal val maxentModel: MaxentModel,
    internal val beamSize: Int,
    /** Language code recorded in `manifest.properties`. */
    public val language: String,
    /** Raw `manifest.properties` entries from the `.bin` archive. */
    public val manifest: Map<String, String>,
) {
    /** Loads a [LemmatizerModel] from raw OpenNLP `.bin` ZIP bytes. */
    public constructor(bytes: ByteArray) : this(OpenNLPModelReader.readArchive(bytes))

    private constructor(archive: ParsedArchive) : this(
        maxentModel = archive.modelEntry("lemmatizer.model"),
        beamSize = archive.manifestInt("BeamSize", 3),
        language = archive.manifest["Language"] ?: "en",
        manifest = archive.manifest,
    ) {
        val factoryName = manifest["factory"]
        if (factoryName != null && factoryName != "opennlp.tools.lemmatizer.LemmatizerFactory") {
            throw IllegalArgumentException(
                "Unsupported LemmatizerModel factory '$factoryName' in commonMain (ADR-0010)",
            )
        }
    }
}

/**
 * Maximum-entropy statistical lemmatizer decoding shortest-edit-script (SES) predictions, matching
 * `opennlp.tools.lemmatizer.LemmatizerME`.
 */
public class LemmatizerME(
    private val model: LemmatizerModel,
) {
    private val beamSearch = BeamSearch<Pair<String, String>>(model.beamSize, model.maxentModel)

    /** Returns predicted lemmas for [toks] with POS tags [tags]. */
    public fun lemmatize(toks: Array<String>, tags: Array<String>): Array<String> {
        require(toks.size == tags.size) {
            "Token count (${toks.size}) must equal POS tag count (${tags.size})"
        }
        if (toks.isEmpty()) return emptyArray()
        val paired = Array(toks.size) { i -> toks[i] to tags[i] }
        val seq = beamSearch.bestSequence(paired, null, ::getContext, null)
        val sesOutcomes = seq.getOutcomes()
        return Array(toks.size) { i ->
            val decoded = decodeShortestEditScript(toks[i].lowercase(), sesOutcomes[i])
            decoded.ifEmpty { "_" }
        }
    }

    private fun getContext(
        index: Int,
        sequence: Array<Pair<String, String>>,
        priorDecisions: Array<String>,
        additionalContext: Array<Any?>?,
    ): Array<String> {
        val lex = sequence[index].first
        val p1 = if (index < 1) "p_1=bos" else "p_1=${priorDecisions[index - 1]}"
        val w0 = "w0=$lex"
        val t0 = "t0=${sequence[index].second}"

        val feats = ArrayList<String>(24)
        feats.add(w0)
        feats.add(t0)
        feats.add(p1)
        feats.add("$p1$t0")
        feats.add("$p1$w0")

        // Suffixes: index 0 is null ("suf=null"), then indices 1..6
        feats.add("suf=null")
        for (i in 1 until 7) {
            feats.add("suf=${lex.substring(maxOf(lex.length - i - 1, 0))}")
        }
        // Prefixes: index 0 is null ("pre=null"), then indices 1..4
        feats.add("pre=null")
        for (i in 1 until 5) {
            feats.add("pre=${lex.substring(0, minOf(i + 1, lex.length))}")
        }
        if ('-' in lex) feats.add("h")
        if (lex.any { it in 'A'..'Z' }) feats.add("c")
        if (lex.any { it in '0'..'9' }) feats.add("d")
        return feats.toTypedArray()
    }

    public companion object {
        /** Decodes an OpenNLP shortest edit script [permutations] against lowercased [word]. */
        public fun decodeShortestEditScript(word: String, permutations: String): String {
            if (permutations == "O") return word
            val sb = StringBuilder(word.reversed())
            var i = 0
            while (i < permutations.length) {
                val op = permutations[i++]
                when (op) {
                    'R' -> {
                        if (i + 2 >= permutations.length) return word
                        val pos = permutations[i++].digitToIntOrNull() ?: return word
                        val oldCh = permutations[i++]
                        val newCh = permutations[i++]
                        if (sb.length <= pos) return word
                        if (sb[pos] == oldCh) sb[pos] = newCh
                    }
                    'I' -> {
                        if (i + 1 >= permutations.length) return word
                        val pos = permutations[i++].digitToIntOrNull() ?: return word
                        val insCh = permutations[i++]
                        if (sb.length < pos) return word
                        sb.insert(pos, insCh)
                    }
                    'D' -> {
                        if (i >= permutations.length) return word
                        val pos = permutations[i++].digitToIntOrNull() ?: return word
                        if (i < permutations.length) i++ // skip deleted char marker
                        if (sb.length <= pos) return word
                        sb.deleteAt(pos)
                    }
                }
            }
            return sb.reversed().toString()
        }
    }
}

/** Named entity sequence codec (`BIO` vs `BILOU`), matching `opennlp.tools.namefind.BioCodec` / `BilouCodec`. */
internal interface SequenceCodec<T> {
    fun decode(c: List<String>): Array<Span>
    fun createSequenceValidator(): SequenceValidator<T>
}

internal class BioCodec : SequenceCodec<String> {
    override fun decode(c: List<String>): Array<Span> {
        var start = -1
        var type: String? = null
        val spans = ArrayList<Span>()
        for (i in c.indices) {
            val outcome = c[i]
            when {
                outcome.endsWith(START_SUFFIX) -> {
                    if (start != -1) spans.add(Span(start, i, type))
                    start = i
                    type = outcome.removeSuffix(START_SUFFIX)
                }
                outcome.endsWith(CONTINUE_SUFFIX) -> Unit
                else -> {
                    if (start != -1) {
                        spans.add(Span(start, i, type))
                        start = -1
                        type = null
                    }
                }
            }
        }
        if (start != -1) spans.add(Span(start, c.size, type))
        return spans.toTypedArray()
    }

    override fun createSequenceValidator(): SequenceValidator<String> = SequenceValidator { i, _, outcomes, outcome ->
        if (!outcome.endsWith(CONTINUE_SUFFIX)) return@SequenceValidator true
        if (i == 0) return@SequenceValidator false
        val prev = outcomes[i - 1]
        if (prev == OTHER) return@SequenceValidator false
        val curPrefix = outcome.removeSuffix(CONTINUE_SUFFIX)
        val prevPrefix = when {
            prev.endsWith(START_SUFFIX) -> prev.removeSuffix(START_SUFFIX)
            prev.endsWith(CONTINUE_SUFFIX) -> prev.removeSuffix(CONTINUE_SUFFIX)
            else -> prev
        }
        curPrefix == prevPrefix
    }

    companion object {
        const val START_SUFFIX = "-start"
        const val CONTINUE_SUFFIX = "-cont"
        const val OTHER = "other"
    }
}

/**
 * OpenNLP Named Entity Recognition binary model (`.bin`), matching
 * `opennlp.tools.namefind.TokenNameFinderModel`.
 */
public class TokenNameFinderModel internal constructor(
    internal val maxentModel: MaxentModel,
    internal val featureGenerator: AdaptiveFeatureGenerator,
    internal val beamSize: Int,
    internal val sequenceCodec: SequenceCodec<String>,
    /** Language code recorded in `manifest.properties`. */
    public val language: String,
    /** Raw `manifest.properties` entries from the `.bin` archive. */
    public val manifest: Map<String, String>,
) {
    /** Loads a [TokenNameFinderModel] from raw OpenNLP `.bin` ZIP bytes. */
    public constructor(bytes: ByteArray) : this(OpenNLPModelReader.readArchive(bytes))

    private constructor(archive: ParsedArchive) : this(
        maxentModel = archive.modelEntry("nameFinder.model"),
        featureGenerator = archive.entries["generator.featuregen"]
            ?.let { FeatureGeneratorXmlFactory.createFromXml(it) }
            ?: defaultNerFeatureGenerator(),
        beamSize = archive.manifestInt("BeamSize", 3),
        sequenceCodec = resolveCodec(archive.manifest["sequenceCodecImplName"]),
        language = archive.manifest["Language"] ?: "en",
        manifest = archive.manifest,
    ) {
        val factoryName = manifest["factory"]
        if (factoryName != null && factoryName != "opennlp.tools.namefind.TokenNameFinderFactory") {
            throw IllegalArgumentException(
                "Unsupported TokenNameFinderModel factory '$factoryName' in commonMain (ADR-0010)",
            )
        }
    }

    private companion object {
        fun resolveCodec(name: String?): SequenceCodec<String> = when (name) {
            null, "opennlp.tools.namefind.BioCodec" -> BioCodec()
            else -> throw IllegalArgumentException(
                "Unsupported NER sequence codec '$name' in commonMain (ADR-0010)",
            )
        }

        fun defaultNerFeatureGenerator(): AdaptiveFeatureGenerator = CachedFeatureGenerator(
            AggregatedFeatureGenerator(
                listOf(
                    WindowFeatureGenerator(TokenClassFeatureGenerator(), 2, 2),
                    WindowFeatureGenerator(TokenFeatureGenerator(lowercase = true), 2, 2),
                    DefinitionFeatureGenerator(),
                    PreviousMapFeatureGenerator(),
                    BigramNameFeatureGenerator(),
                    SentenceFeatureGenerator(isGenerateFirstWordFeature = true, isGenerateLastWordFeature = false),
                ),
            ),
        )
    }
}

/**
 * Statistical named entity recognizer using beam search and adaptive document-level context,
 * matching `opennlp.tools.namefind.NameFinderME`.
 */
public class NameFinderME(
    private val model: TokenNameFinderModel,
) {
    private val beamSearch = BeamSearch<String>(model.beamSize, model.maxentModel)
    private val validator = model.sequenceCodec.createSequenceValidator()
    private val featureGen = model.featureGenerator
    private var bestSequence: Sequence? = null

    /** Detects named entity token [Span]s within [tokens]. */
    public fun find(tokens: Array<String>): Array<Span> {
        if (tokens.isEmpty()) return emptyArray()
        val seq = beamSearch.bestSequence(tokens, null, ::getContext, validator)
        bestSequence = seq
        val outcomes = seq.getOutcomes()
        featureGen.updateAdaptiveData(tokens, outcomes.toTypedArray())
        val spans = model.sequenceCodec.decode(outcomes)
        val seqProbs = seq.getProbsList()
        return Array(spans.size) { i ->
            val sp = spans[i]
            val prob = if (sp.start < seqProbs.size) {
                var minP = 1.0
                for (k in sp.start until sp.end) {
                    minP = minOf(minP, seqProbs[k])
                }
                minP
            } else {
                0.0
            }
            sp.copy(prob = prob)
        }
    }

    /** Clears per-document adaptive context across sentences/documents. */
    public fun clearAdaptiveData() {
        featureGen.clearAdaptiveData()
    }

    /** Populates [probs] with per-token entity probabilities from the most recent [find] call. */
    public fun probs(probs: DoubleArray) {
        val seqProbs = bestSequence?.getProbsList() ?: return
        for (i in 0 until minOf(probs.size, seqProbs.size)) {
            probs[i] = seqProbs[i]
        }
    }

    private fun getContext(
        index: Int,
        tokens: Array<String>,
        preds: Array<String>,
        additionalContext: Array<Any?>?,
    ): Array<String> {
        val feats = ArrayList<String>(32)
        if (feats.isEmpty()) featureGen.createFeatures(feats, tokens, index, preds)
        val po = if (index > 0) preds[index - 1] else "other"
        val ppo = if (index > 1) preds[index - 2] else "other"
        val wc = FeatureGeneratorUtils.tokenFeature(tokens[index])
        feats.add("po=$po")
        feats.add("ppo=$ppo")
        feats.add("pow=$po,${tokens[index]}")
        feats.add("powf=$po,$wc")
        return feats.toTypedArray()
    }
}
