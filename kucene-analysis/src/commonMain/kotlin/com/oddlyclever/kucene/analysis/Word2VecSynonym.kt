package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Word2Vec dictionary entry pairing an indexed [term] with its embedding [vector], mirroring
 * Apache Lucene's `org.apache.lucene.util.TermAndVector`.
 */
public class TermAndVector(
    public val term: String,
    vector: FloatArray,
) {
    private val data: FloatArray = vector.copyOf()

    /** Returns a copy of this entry's embedding vector. */
    public val vector: FloatArray
        get() = data.copyOf()

    /** Number of dimensions in [vector]. */
    public val size: Int
        get() = data.size

    /**
     * Returns a copy whose vector is L2-normalized to unit length (leaving zero vectors unchanged),
     * matching Lucene's `VectorUtil.l2normalize`.
     */
    public fun normalizeVector(): TermAndVector {
        var sumSq = 0.0
        for (v in data) {
            sumSq += v.toDouble() * v.toDouble()
        }
        val norm = sqrt(sumSq)
        val normalized = if (norm > 0.0) {
            FloatArray(data.size) { i -> (data[i] / norm).toFloat() }
        } else {
            data.copyOf()
        }
        return TermAndVector(term, normalized)
    }

    internal fun rawVector(): FloatArray = data

    override fun equals(other: Any?): Boolean =
        this === other || (other is TermAndVector && term == other.term && data.contentEquals(other.data))

    override fun hashCode(): Int = 31 * term.hashCode() + data.contentHashCode()

    override fun toString(): String = "$term [${data.joinToString(",")}]"
}

/**
 * Word2Vec synonym suggestion pairing a synonym [term] with its similarity [boost], mirroring
 * Apache Lucene's `org.apache.lucene.analysis.synonym.word2vec.TermAndBoost`.
 */
public data class TermAndBoost(
    public val term: String,
    public val boost: Float,
)

/**
 * In-memory container of normalized Word2Vec term embeddings keyed by term and ordinal, mirroring
 * Apache Lucene's `org.apache.lucene.analysis.synonym.word2vec.Word2VecModel`.
 */
public class Word2VecModel private constructor(
    private val dictionarySize: Int,
    private val vectorDimension: Int,
    private val entries: Array<TermAndVector?>,
    private val termToOrd: HashMap<String, Int>,
    private var loadedCount: Int,
) {
    /** Creates a new empty model pre-sized for [dictionarySize] terms of [vectorDimension] dims. */
    public constructor(
        dictionarySize: Int,
        vectorDimension: Int,
    ) : this(
        dictionarySize = dictionarySize,
        vectorDimension = vectorDimension,
        entries = arrayOfNulls(dictionarySize),
        termToOrd = HashMap(dictionarySize * 2),
        loadedCount = 0,
    ) {
        require(dictionarySize >= 0) { "dictionarySize must be non-negative (was $dictionarySize)" }
        require(vectorDimension > 0) { "vectorDimension must be positive (was $vectorDimension)" }
    }

    /** Vector dimensionality for all terms in this model. */
    public val dimension: Int
        get() = vectorDimension

    /** Number of term vectors currently loaded (or configured [dictionarySize]). */
    public val size: Int
        get() = loadedCount

    /** L2-normalizes and appends [modelEntry] to this model. */
    public fun addTermAndVector(modelEntry: TermAndVector) {
        require(modelEntry.size == vectorDimension) {
            "Expected vector dimension $vectorDimension for '${modelEntry.term}', got ${modelEntry.size}"
        }
        check(loadedCount < dictionarySize) {
            "Word2VecModel capacity ($dictionarySize) exceeded"
        }
        val normalized = modelEntry.normalizeVector()
        val ord = loadedCount++
        entries[ord] = normalized
        termToOrd[normalized.term] = ord
    }

    /** Returns the normalized vector at ordinal [targetOrd]. */
    public fun vectorValue(targetOrd: Int): FloatArray {
        val entry = entries[targetOrd]
            ?: throw IndexOutOfBoundsException("No entry at ordinal $targetOrd")
        return entry.vector
    }

    internal fun rawVectorAt(targetOrd: Int): FloatArray = entries[targetOrd]!!.rawVector()

    /** Returns a copy of the normalized vector for [term], or `null` if unknown. */
    public fun vectorValue(term: String): FloatArray? {
        val ord = termToOrd[term] ?: return null
        return entries[ord]?.vector
    }

    internal fun rawVectorFor(term: String): FloatArray? {
        val ord = termToOrd[term] ?: return null
        return entries[ord]?.rawVector()
    }

    /** Returns the term string stored at ordinal [targetOrd]. */
    public fun termValue(targetOrd: Int): String =
        entries[targetOrd]?.term ?: throw IndexOutOfBoundsException("No entry at ordinal $targetOrd")

    /** Returns a shallow structural copy sharing immutable entries, matching Lucene's `copy()`. */
    public fun copy(): Word2VecModel =
        Word2VecModel(dictionarySize, vectorDimension, entries.copyOf(), HashMap(termToOrd), loadedCount)

    public companion object {
        /**
         * Parses a whitespace-delimited DL4J `syn0` embedding file (header line `"<size> <dim>"`
         * followed by `"<term|b64:...> <v0> <v1> ..."` lines) into a [Word2VecModel].
         */
        public fun parseDl4jText(text: String): Word2VecModel {
            val lines = text.split('\n').map { it.trimEnd('\r') }.filter { it.isNotEmpty() }
            require(lines.isNotEmpty()) { "Word2Vec model text is empty" }
            val headerTokens = lines[0].trim().split(' ')
            require(headerTokens.size == 2) { "Invalid Word2Vec header line: '${lines[0]}'" }
            val dictSize = headerTokens[0].toIntOrNull()
                ?: throw IllegalArgumentException("Invalid dictionarySize in header: '${lines[0]}'")
            val dim = headerTokens[1].toIntOrNull()
                ?: throw IllegalArgumentException("Invalid vectorDimension in header: '${lines[0]}'")

            val model = Word2VecModel(dictSize, dim)
            var isB64: Boolean? = null
            for (lineIdx in 1 until lines.size) {
                val parts = lines[lineIdx].trimEnd().split(' ')
                val rawTerm = parts[0]
                if (isB64 == null) {
                    isB64 = rawTerm.length >= 4 && rawTerm.substring(0, 3).equals("b64", ignoreCase = true)
                }
                val term = if (isB64) decodeBase64Utf8(rawTerm.substring(4)) else rawTerm
                val vec = FloatArray(parts.size - 1)
                require(vec.size == dim) {
                    "Word2Vec model corrupted: declared vector size $dim but found ${vec.size} for '$term'"
                }
                for (i in 1 until parts.size) {
                    vec[i - 1] = parts[i].toFloat()
                }
                model.addTermAndVector(TermAndVector(term, vec))
            }
            return model
        }
    }
}

/**
 * Nearest-neighbor synonym lookup over a [Word2VecModel] using Lucene's `DOT_PRODUCT` unit-interval
 * similarity `(1f + dot(u, v)) / 2f`, mirroring Apache Lucene's `Word2VecSynonymProvider`.
 */
public class Word2VecSynonymProvider(
    private val word2VecModel: Word2VecModel,
) {
    /**
     * Returns up to [maxSynonymsPerTerm] nearest synonyms for [term] whose scaled dot-product
     * similarity meets or exceeds [minAcceptedSimilarity], ordered by descending boost.
     */
    public fun getSynonyms(
        term: String,
        maxSynonymsPerTerm: Int,
        minAcceptedSimilarity: Float,
    ): List<TermAndBoost> {
        require(maxSynonymsPerTerm >= 0) { "maxSynonymsPerTerm must be non-negative (was $maxSynonymsPerTerm)" }
        if (maxSynonymsPerTerm == 0 || word2VecModel.size == 0) {
            return emptyList()
        }
        val query = word2VecModel.rawVectorFor(term) ?: return emptyList()

        val scored = ArrayList<ScoredSynonym>()
        for (ord in 0 until word2VecModel.size) {
            val candidateTerm = word2VecModel.termValue(ord)
            if (candidateTerm == term) continue
            val candidateVec = word2VecModel.rawVectorAt(ord)
            var dot = 0f
            for (d in query.indices) {
                dot += query[d] * candidateVec[d]
            }
            val similarity = min(1f, max((1f + dot) / 2f, 0f))
            if (similarity >= minAcceptedSimilarity) {
                scored.add(ScoredSynonym(candidateTerm, similarity, ord))
            }
        }

        scored.sortWith(compareByDescending<ScoredSynonym> { it.boost }.thenBy { it.ord })
        val limit = min(maxSynonymsPerTerm, scored.size)
        val out = ArrayList<TermAndBoost>(limit)
        for (i in 0 until limit) {
            val s = scored[i]
            out.add(TermAndBoost(s.term, s.boost))
        }
        return out
    }

    private class ScoredSynonym(
        val term: String,
        val boost: Float,
        val ord: Int,
    )
}

/**
 * Expands each token using nearest neighbors retrieved from [synonymProvider] at the same token
 * position (`posInc = 0`) and character offsets, mirroring Apache Lucene's `Word2VecSynonymFilter`.
 */
public class Word2VecSynonymFilter(
    private val synonymProvider: Word2VecSynonymProvider,
    public val maxSynonymsPerTerm: Int = DEFAULT_MAX_SYNONYMS_PER_TERM,
    public val minAcceptedSimilarity: Float = DEFAULT_MIN_ACCEPTED_SIMILARITY,
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size * 2)
        for (token in tokens) {
            out.add(token)
            val synonyms = synonymProvider.getSynonyms(
                term = token.term,
                maxSynonymsPerTerm = maxSynonymsPerTerm,
                minAcceptedSimilarity = minAcceptedSimilarity,
            )
            for (syn in synonyms) {
                out.add(
                    Token(
                        term = syn.term,
                        position = token.position,
                        startOffset = token.startOffset,
                        endOffset = token.endOffset,
                        positionLength = 1,
                    ),
                )
            }
        }
        return out
    }

    public companion object {
        /** Default maximum number of synonyms emitted per input token (`5`). */
        public const val DEFAULT_MAX_SYNONYMS_PER_TERM: Int = 5

        /** Default minimum normalized cosine/dot similarity required to emit a synonym (`0.8f`). */
        public const val DEFAULT_MIN_ACCEPTED_SIMILARITY: Float = 0.8f
    }
}

private val BASE64_INV = IntArray(128) { -1 }.apply {
    for ((i, ch) in "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".withIndex()) {
        this[ch.code] = i
    }
}

private fun decodeBase64Utf8(encoded: String): String {
    val bytes = ArrayList<Byte>((encoded.length * 3) / 4)
    var buf = 0
    var bits = 0
    for (ch in encoded) {
        if (ch == '=') break
        val code = ch.code
        val val6 = if (code < 128) BASE64_INV[code] else -1
        require(val6 >= 0) { "Invalid base64 character '$ch' in Word2Vec term '$encoded'" }
        buf = (buf shl 6) or val6
        bits += 6
        if (bits >= 8) {
            bits -= 8
            bytes.add(((buf ushr bits) and 0xFF).toByte())
        }
    }
    return ByteArray(bytes.size) { bytes[it] }.decodeToString()
}


/**
 * Pure Kotlin Multiplatform reader for Deeplearning4j (`syn0`) Word2Vec text models, producing a
 * normalized [Word2VecModel], matching Apache Lucene's
 * `org.apache.lucene.analysis.synonym.word2vec.Dl4jModelReader`.
 */
public object Dl4jModelReader {
    /** Parses a DL4J `syn0` formatted model payload [text] into a [Word2VecModel]. */
    public fun read(text: String): Word2VecModel = readSyn0(text)

    /**
     * Parses a DL4J `syn0` formatted model payload [text] (`"<dictSize> <dim>"` header followed by
     * space-separated term + float dimensions, supporting optional `"b64:"` Base64-encoded UTF-8
     * terms).
     */
    public fun readSyn0(text: String): Word2VecModel = Word2VecModel.parseDl4jText(text)

    /** Decodes a DL4J `"b64:<base64>"` term prefix by skipping the 4-character header. */
    public fun decodeB64Term(term: String): String = decodeBase64Utf8(term.substring(4))
}
