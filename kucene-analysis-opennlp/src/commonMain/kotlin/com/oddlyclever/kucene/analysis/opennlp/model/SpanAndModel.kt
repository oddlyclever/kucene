package com.oddlyclever.kucene.analysis.opennlp.model

import com.oddlyclever.kucene.analysis.opennlp.internal.BinaryDataReader
import com.oddlyclever.kucene.analysis.opennlp.internal.PropertiesParser
import com.oddlyclever.kucene.analysis.opennlp.internal.ZipArchive
import kotlin.math.exp
import kotlin.math.ln

/**
 * Character or token index interval `[start, end)` with an optional semantic [type] label and
 * confidence [prob], matching `opennlp.tools.util.Span`.
 */
public data class Span(
    public val start: Int,
    public val end: Int,
    public val type: String? = null,
    public val prob: Double = 0.0,
) : Comparable<Span> {
    init {
        require(start >= 0) { "start index must be zero or greater: $start" }
        require(end >= start) { "start index ($start) must not be larger than end index ($end)" }
    }

    /** Returns the number of elements covered by this span (`end - start`). */
    public fun length(): Int = end - start

    /** Returns the subsequence of [text] covered by this span. */
    public fun getCoveredText(text: CharSequence): CharSequence = text.subSequence(start, end)

    /** Returns `true` if [s] lies completely within `[start, end)`. */
    public fun contains(s: Span): Boolean = start <= s.start && s.end <= end

    /** Returns `true` if [index] lies within `[start, end)`. */
    public fun contains(index: Int): Boolean = index in start until end

    /** Returns `true` if this span begins with [s]. */
    public fun startsWith(s: Span): Boolean = start == s.start && contains(s)

    /** Returns `true` if this span overlaps [s]. */
    public fun intersects(s: Span): Boolean {
        val sstart = s.start
        return contains(s) || s.contains(this) ||
            (start <= sstart && sstart < end) ||
            (sstart <= start && start < s.end)
    }

    /** Returns `true` if this span overlaps [s] without either containing the other. */
    public fun crosses(s: Span): Boolean {
        val sstart = s.start
        return !contains(s) && !s.contains(this) &&
            ((start <= sstart && sstart < end) || (sstart <= start && start < s.end))
    }

    override fun compareTo(other: Span): Int {
        if (start < other.start) return -1
        if (start > other.start) return 1
        if (end > other.end) return -1
        if (end < other.end) return 1
        val t1 = type ?: ""
        val t2 = other.type ?: ""
        return t1.compareTo(t2)
    }

    public companion object {
        /** Extracts strings from [s] corresponding to each span in [spans]. */
        public fun spansToStrings(spans: Array<Span>, s: CharSequence): Array<String> =
            Array(spans.size) { i -> spans[i].getCoveredText(s).toString() }

        /** Joins the space-delimited tokens in each span from [tokens]. */
        public fun spansToStrings(spans: Array<Span>, tokens: Array<String>): Array<String> =
            Array(spans.size) { i ->
                val sp = spans[i]
                (sp.start until sp.end).joinToString(" ") { tokens[it] }
            }
    }
}

/**
 * Abstract classification model interface for OpenNLP `GIS` and `Perceptron` predictors, matching
 * `opennlp.tools.ml.model.MaxentModel`.
 */
public interface MaxentModel {
    /** Evaluates [context] and returns outcome probabilities aligned with [getOutcome]. */
    public fun eval(context: Array<String>): DoubleArray

    /** Evaluates [context] into [probs] and returns it. */
    public fun eval(context: Array<String>, probs: DoubleArray): DoubleArray

    /** Evaluates weighted [context] predicates with optional [values] into [probs]. */
    public fun eval(context: Array<String>, values: FloatArray?, probs: DoubleArray): DoubleArray

    /** Returns the best-scoring outcome label for outcome probabilities [outcomes]. */
    public fun getBestOutcome(outcomes: DoubleArray): String

    /** Returns the string label for outcome ordinal [i]. */
    public fun getOutcome(i: Int): String

    /** Returns the ordinal index of [outcome], or `-1` if absent. */
    public fun getIndex(outcome: String): Int

    /** Total number of outcome labels in this model. */
    public fun getNumOutcomes(): Int
}

internal class PredContext(
    val outcomes: IntArray,
    val parameters: DoubleArray,
)

/** OpenNLP Maximum Entropy (`GIS`) binary classification model. */
public class GISModel internal constructor(
    private val outcomeNames: Array<String>,
    private val predicates: Map<String, PredContext>,
) : MaxentModel {
    private val numOutcomes: Int = outcomeNames.size
    private val outcomeIndex: Map<String, Int> = outcomeNames.withIndex().associate { it.value to it.index }
    private val iprob: Double = if (numOutcomes > 0) 1.0 / numOutcomes else 0.0
    private val logPrior: Double = if (iprob > 0.0) ln(iprob) else 0.0

    override fun eval(context: Array<String>): DoubleArray =
        eval(context, null, DoubleArray(numOutcomes))

    override fun eval(context: Array<String>, probs: DoubleArray): DoubleArray =
        eval(context, null, probs)

    override fun eval(context: Array<String>, values: FloatArray?, probs: DoubleArray): DoubleArray {
        val outsums = probs
        for (oid in 0 until numOutcomes) {
            outsums[oid] = logPrior
        }
        for (ci in context.indices) {
            val ctx = predicates[context[ci]] ?: continue
            val value = values?.get(ci)?.toDouble() ?: 1.0
            val activeOutcomes = ctx.outcomes
            val activeParams = ctx.parameters
            for (ai in activeOutcomes.indices) {
                val oid = activeOutcomes[ai]
                outsums[oid] += activeParams[ai] * value
            }
        }
        var normal = 0.0
        for (oid in 0 until numOutcomes) {
            val e = exp(outsums[oid])
            outsums[oid] = e
            normal += e
        }
        if (normal > 0.0) {
            for (oid in 0 until numOutcomes) {
                outsums[oid] /= normal
            }
        }
        return outsums
    }

    override fun getBestOutcome(outcomes: DoubleArray): String {
        var bestIdx = 0
        for (i in 1 until outcomes.size) {
            if (outcomes[i] > outcomes[bestIdx]) bestIdx = i
        }
        return outcomeNames[bestIdx]
    }

    override fun getOutcome(i: Int): String = outcomeNames[i]

    override fun getIndex(outcome: String): Int = outcomeIndex[outcome] ?: -1

    override fun getNumOutcomes(): Int = numOutcomes
}

/** OpenNLP Averaged Perceptron binary classification model. */
public class PerceptronModel internal constructor(
    private val outcomeNames: Array<String>,
    private val predicates: Map<String, PredContext>,
) : MaxentModel {
    private val numOutcomes: Int = outcomeNames.size
    private val outcomeIndex: Map<String, Int> = outcomeNames.withIndex().associate { it.value to it.index }

    override fun eval(context: Array<String>): DoubleArray =
        eval(context, null, DoubleArray(numOutcomes))

    override fun eval(context: Array<String>, probs: DoubleArray): DoubleArray =
        eval(context, null, probs)

    override fun eval(context: Array<String>, values: FloatArray?, probs: DoubleArray): DoubleArray {
        val outsums = probs
        for (oid in 0 until numOutcomes) {
            outsums[oid] = 0.0
        }
        for (ci in context.indices) {
            val ctx = predicates[context[ci]] ?: continue
            val value = values?.get(ci)?.toDouble() ?: 1.0
            val activeOutcomes = ctx.outcomes
            val activeParams = ctx.parameters
            for (ai in activeOutcomes.indices) {
                outsums[activeOutcomes[ai]] += activeParams[ai] * value
            }
        }
        var maxPrior = 1.0
        for (oid in 0 until numOutcomes) {
            val absVal = kotlin.math.abs(outsums[oid])
            if (absVal > maxPrior) maxPrior = absVal
        }
        var normal = 0.0
        for (oid in 0 until numOutcomes) {
            val e = exp(outsums[oid] / maxPrior)
            outsums[oid] = e
            normal += e
        }
        if (normal > 0.0) {
            for (oid in 0 until numOutcomes) {
                outsums[oid] /= normal
            }
        }
        return outsums
    }

    override fun getBestOutcome(outcomes: DoubleArray): String {
        var bestIdx = 0
        for (i in 1 until outcomes.size) {
            if (outcomes[i] > outcomes[bestIdx]) bestIdx = i
        }
        return outcomeNames[bestIdx]
    }

    override fun getOutcome(i: Int): String = outcomeNames[i]

    override fun getIndex(outcome: String): Int = outcomeIndex[outcome] ?: -1

    override fun getNumOutcomes(): Int = numOutcomes
}

internal object OpenNLPModelReader {
    fun readBinaryModel(bytes: ByteArray): MaxentModel {
        val reader = BinaryDataReader(bytes)
        return when (val modelType = reader.readUTF()) {
            "GIS" -> {
                reader.readInt() // correctionConstant (written for format compatibility)
                reader.readDouble() // correctionParameter
                val (outcomes, predicates) = readCommonModelBody(reader)
                GISModel(outcomes, predicates)
            }
            "Perceptron" -> {
                val (outcomes, predicates) = readCommonModelBody(reader)
                PerceptronModel(outcomes, predicates)
            }
            else -> throw IllegalArgumentException(
                "Unsupported OpenNLP binary model type '$modelType'; only GIS and Perceptron are supported",
            )
        }
    }

    fun readArchive(zipBytes: ByteArray): ParsedArchive {
        val entries = ZipArchive.readEntries(zipBytes)
        val manifestBytes = entries["manifest.properties"]
            ?: throw IllegalArgumentException("Invalid OpenNLP model archive: missing manifest.properties")
        val manifest = PropertiesParser.parse(manifestBytes.decodeToString())
        return ParsedArchive(manifest, entries)
    }

    private fun readCommonModelBody(reader: BinaryDataReader): Pair<Array<String>, Map<String, PredContext>> {
        val numOutcomes = reader.readInt()
        val outcomes = Array(numOutcomes) { reader.readUTF() }

        val numPatterns = reader.readInt()
        val patternCounts = IntArray(numPatterns)
        val patternOutcomes = Array(numPatterns) { IntArray(0) }
        for (i in 0 until numPatterns) {
            val parts = reader.readUTF().split(' ')
            patternCounts[i] = parts[0].toInt()
            patternOutcomes[i] = IntArray(parts.size - 1) { j -> parts[j + 1].toInt() }
        }

        val numPredicates = reader.readInt()
        val predNames = Array(numPredicates) { reader.readUTF() }

        val predicates = HashMap<String, PredContext>(numPredicates * 2)
        var predIdx = 0
        for (pIdx in 0 until numPatterns) {
            val count = patternCounts[pIdx]
            val activeOutcomes = patternOutcomes[pIdx]
            repeat(count) {
                val predName = predNames[predIdx++]
                val params = DoubleArray(activeOutcomes.size) { reader.readDouble() }
                predicates[predName] = PredContext(activeOutcomes, params)
            }
        }
        return outcomes to predicates
    }
}

internal class ParsedArchive(
    val manifest: Map<String, String>,
    val entries: Map<String, ByteArray>,
) {
    fun modelEntry(preferredName: String): MaxentModel {
        val bytes = entries[preferredName]
            ?: entries.entries.firstOrNull { it.key.endsWith(".model") }?.value
            ?: throw IllegalArgumentException("Invalid OpenNLP model archive: missing $preferredName")
        return OpenNLPModelReader.readBinaryModel(bytes)
    }

    fun manifestInt(key: String, defaultValue: Int): Int =
        manifest[key]?.toIntOrNull() ?: defaultValue

    fun manifestBoolean(key: String, defaultValue: Boolean): Boolean =
        when (manifest[key]?.lowercase()) {
            "true" -> true
            "false" -> false
            else -> defaultValue
        }
}

/** Scored sequence produced by [BeamSearch], matching `opennlp.tools.util.Sequence`. */
public class Sequence(
    outcomes: List<String> = emptyList(),
    probs: List<Double> = emptyList(),
    score: Double = 0.0,
) : Comparable<Sequence> {
    private val outcomesList: MutableList<String> = outcomes.toMutableList()
    private val probsList: MutableList<Double> = probs.toMutableList()

    /** Cumulative log-probability score for this sequence. */
    public var score: Double = score
        private set

    internal constructor(parent: Sequence, outcome: String, prob: Double) : this(
        parent.outcomesList,
        parent.probsList,
        parent.score + ln(prob),
    ) {
        outcomesList.add(outcome)
        probsList.add(prob)
    }

    /** Returns ordered outcome tags chosen along this path. */
    public fun getOutcomes(): List<String> = outcomesList

    /** Returns per-step outcome probabilities as a new [DoubleArray]. */
    public fun getProbs(): DoubleArray = probsList.toDoubleArray()

    /** Returns per-step outcome probabilities as a list. */
    public fun getProbsList(): List<Double> = probsList

    override fun compareTo(other: Sequence): Int = other.score.compareTo(score)
}

/**
 * Constraint predicate restricting valid tag transitions during [BeamSearch], matching
 * `opennlp.tools.util.SequenceValidator`.
 */
public fun interface SequenceValidator<T> {
    /** Returns `true` if assigning [outcome] at index [i] of [inputSequence] given [outcomesSequence] is valid. */
    public fun validSequence(
        i: Int,
        inputSequence: Array<T>,
        outcomesSequence: Array<String>,
        outcome: String,
    ): Boolean
}

/**
 * Fixed-width Viterbi/beam decoder over token sequences, matching
 * `opennlp.tools.ml.BeamSearch`.
 */
public class BeamSearch<T>(
    private val size: Int,
    private val model: MaxentModel,
    private val zeroLog: Double = -100000.0,
) {
    /** Returns the highest-scoring decoded [Sequence]. */
    public fun bestSequence(
        sequence: Array<T>,
        additionalContext: Array<Array<String>?>?,
        contextGenerator: (Int, Array<T>, Array<String>, Array<Any?>?) -> Array<String>,
        validator: SequenceValidator<T>?,
    ): Sequence = bestSequences(1, sequence, additionalContext, zeroLog, contextGenerator, validator)[0]

    /** Returns up to [numSequences] best-scoring decoded [Sequence] candidates. */
    public fun bestSequences(
        numSequences: Int,
        sequence: Array<T>,
        additionalContext: Array<Array<String>?>?,
        minSequenceScore: Double = zeroLog,
        contextGenerator: (Int, Array<T>, Array<String>, Array<Any?>?) -> Array<String>,
        validator: SequenceValidator<T>?,
    ): Array<Sequence> {
        var prev = ArrayList<Sequence>(size)
        var next = ArrayList<Sequence>(size)
        prev.add(Sequence())
        val probs = DoubleArray(model.getNumOutcomes())
        val contextsCache = HashMap<Int, DoubleArray>()

        for (i in sequence.indices) {
            next.clear()
            val prevCount = prev.size
            for (sz in 0 until prevCount) {
                val top = prev[sz]
                val tmpOutcomes = top.getOutcomes().toTypedArray()
                @Suppress("UNCHECKED_CAST")
                val ctx = contextGenerator(i, sequence, tmpOutcomes, additionalContext as Array<Any?>?)
                val scores = model.eval(ctx, probs).copyOf()
                var max = 0.0
                for (oi in scores.indices) {
                    if (scores[oi] > max) max = scores[oi]
                }
                val cutoff = max * 0.01 // OpenNLP default min prob ratio optimization check via minScore below
                val minScore = maxOf(minSequenceScore, top.score)
                var validCount = 0
                for (p in scores.indices) {
                    val outcome = model.getOutcome(p)
                    if (validator == null || validator.validSequence(i, sequence, tmpOutcomes, outcome)) {
                        validCount++
                        val prob = scores[p]
                        if (prob > 0.0 && (top.score + ln(prob)) >= minSequenceScore) {
                            next.add(Sequence(top, outcome, prob))
                        }
                    }
                }
                // Fallback if every valid transition fell below minSequenceScore
                if (next.isEmpty() && validCount > 0) {
                    var bestP = -1
                    var bestVal = -1.0
                    for (p in scores.indices) {
                        val outcome = model.getOutcome(p)
                        if ((validator == null || validator.validSequence(i, sequence, tmpOutcomes, outcome)) &&
                            scores[p] > bestVal
                        ) {
                            bestVal = scores[p]
                            bestP = p
                        }
                    }
                    if (bestP >= 0) {
                        next.add(Sequence(top, model.getOutcome(bestP), bestVal.coerceAtLeast(1e-12)))
                    }
                }
            }
            next.sort()
            if (next.size > size) {
                next = ArrayList(next.subList(0, size))
            }
            val tmp = prev
            prev = next
            next = tmp
            contextsCache.clear()
        }

        val count = minOf(numSequences, prev.size)
        return Array(count) { i -> prev[i] }
    }
}
