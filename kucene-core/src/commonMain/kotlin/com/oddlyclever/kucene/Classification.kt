package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.Terms
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * The result of a call to [Classifier.assignClass] or [DocumentClassifier.assignClass], holding
 * the [assignedClass] of type [T] and its [score].
 *
 * Natural ordering compares descending by [score] so sorted lists place the highest-scoring class
 * first, matching Lucene's `ClassificationResult`.
 */
public data class ClassificationResult<T>(
    public val assignedClass: T,
    public val score: Double,
) : Comparable<ClassificationResult<T>> {
    override fun compareTo(other: ClassificationResult<T>): Int = other.score.compareTo(this.score)
}

/**
 * Assigns classes of type [T] to plain-text inputs, matching Lucene's `Classifier`.
 */
public interface Classifier<T> {
    /** Assigns the highest-scoring class (with score) to [text], or `null` if no class applies. */
    public fun assignClass(text: String): ClassificationResult<T>?

    /** Returns all candidate classes assigned to [text], sorted descending by score. */
    public fun getClasses(text: String): List<ClassificationResult<T>>

    /** Returns the top [max] candidate classes assigned to [text], sorted descending by score. */
    public fun getClasses(text: String, max: Int): List<ClassificationResult<T>>
}

/**
 * Assigns classes of type [T] to structured [Document] inputs, matching Lucene's `DocumentClassifier`.
 */
public interface DocumentClassifier<T> {
    /** Assigns the highest-scoring class (with score) to [document], or `null` if no class applies. */
    public fun assignClass(document: Document): ClassificationResult<T>?

    /** Returns all candidate classes assigned to [document], sorted descending by score. */
    public fun getClasses(document: Document): List<ClassificationResult<T>>

    /** Returns the top [max] candidate classes assigned to [document], sorted descending by score. */
    public fun getClasses(document: Document, max: Int): List<ClassificationResult<T>>
}

private fun f32(x: Float): Float = Float.fromBits(x.toRawBits())

private fun compareUnsignedUtf8(a: String, b: String): Int {
    val ab = a.encodeToByteArray()
    val bb = b.encodeToByteArray()
    val len = minOf(ab.size, bb.size)
    for (i in 0 until len) {
        val diff = (ab[i].toInt() and 0xFF) - (bb[i].toInt() and 0xFF)
        if (diff != 0) return diff
    }
    return ab.size - bb.size
}

internal fun readerDocFreq(reader: IndexReader, field: String, term: String): Int {
    var total = 0
    for (ctx in reader.leaves()) {
        val terms = ctx.reader.terms(field) ?: continue
        val te = terms.iterator()
        if (te.seekExact(term)) {
            total += te.docFreq()
        }
    }
    return total
}

internal fun readerSumDocFreqAndDocCount(reader: IndexReader, field: String): Pair<Long, Int> {
    var sumDocFreq = 0L
    var docCount = 0
    var seenField = false
    var invalidDocCount = false
    for (ctx in reader.leaves()) {
        val terms = ctx.reader.terms(field) ?: continue
        seenField = true
        val dc = terms.docCount()
        if (dc < 0) invalidDocCount = true else docCount += dc
        val te = terms.iterator()
        while (te.next() != null) {
            sumDocFreq += te.docFreq().toLong()
        }
    }
    return sumDocFreq to if (!seenField || invalidDocCount) -1 else docCount
}

internal fun readerUniqueClassTerms(reader: IndexReader, field: String): List<String> {
    val unique = HashSet<String>()
    for (ctx in reader.leaves()) {
        val terms = ctx.reader.terms(field) ?: continue
        val te = terms.iterator()
        while (true) {
            val t = te.next() ?: break
            if (t.isNotEmpty()) unique.add(t)
        }
    }
    return unique.sortedWith(::compareUnsignedUtf8)
}

internal fun countMatches(searcher: IndexSearcher, query: Query): Int = searcher.search(query, topN = 0).totalHits

internal fun normClassificationResults(
    assignedClasses: List<ClassificationResult<String>>,
): List<ClassificationResult<String>> {
    if (assignedClasses.isEmpty()) return emptyList()
    val sorted = assignedClasses.sorted()
    val smax = sorted[0].score
    var sumLog = 0.0
    for (cr in sorted) {
        sumLog += exp(cr.score - smax)
    }
    val loga = smax + ln(sumLog)
    return sorted.map { cr ->
        ClassificationResult(cr.assignedClass, exp(cr.score - loga))
    }
}

internal fun parseFieldSpec(spec: String): Pair<String, Float> {
    val caret = spec.indexOf('^')
    return if (caret >= 0) {
        spec.substring(0, caret) to spec.substring(caret + 1).toFloat()
    } else {
        spec to 1.0f
    }
}

/**
 * Multinomial Naive Bayes text classifier with add-1 Laplace smoothing over indexed documents,
 * matching Lucene's `SimpleNaiveBayesClassifier`.
 *
 * Optional [query] restricts which indexed documents contribute training counts; [classFieldName]
 * holds the target class term; [textFieldNames] lists the text fields analyzed by [analyzer].
 */
public open class SimpleNaiveBayesClassifier(
    protected val reader: IndexReader,
    protected val analyzer: Analyzer? = StandardAnalyzer,
    protected val query: Query? = null,
    protected val classFieldName: String,
    vararg textFieldNames: String,
) : Classifier<String> {

    /** Field names inspected when tokenizing and scoring text inputs. */
    protected val textFieldNames: List<String> = textFieldNames.toList()

    /** Searcher bound to [reader] used for training term-class co-occurrence counts. */
    protected val indexSearcher: IndexSearcher = IndexSearcher(reader)

    override fun assignClass(text: String): ClassificationResult<String>? {
        val assignedClasses = assignClassNormalizedList(text)
        var assignedClass: ClassificationResult<String>? = null
        var maxScore = -Double.MAX_VALUE
        for (c in assignedClasses) {
            if (c.score > maxScore) {
                assignedClass = c
                maxScore = c.score
            }
        }
        return assignedClass
    }

    override fun getClasses(text: String): List<ClassificationResult<String>> =
        assignClassNormalizedList(text).sorted()

    override fun getClasses(text: String, max: Int): List<ClassificationResult<String>> =
        getClasses(text).take(max.coerceAtLeast(0))

    /** Computes normalized `[0, 1]` class probabilities for raw [inputDocument] text. */
    protected open fun assignClassNormalizedList(inputDocument: String): List<ClassificationResult<String>> {
        val classTerms = readerUniqueClassTerms(reader, classFieldName)
        if (classTerms.isEmpty()) return emptyList()
        val tokenizedText = tokenize(inputDocument)
        val docsWithClassSize = countDocsWithClass()
        val assignedClasses = ArrayList<ClassificationResult<String>>(classTerms.size)
        for (c in classTerms) {
            val clVal = calculateLogPrior(c, docsWithClassSize) +
                calculateLogLikelihood(tokenizedText, c, docsWithClassSize)
            assignedClasses.add(ClassificationResult(c, clVal))
        }
        return normClassificationResults(assignedClasses)
    }

    /** Returns the number of documents that contain at least one value in [classFieldName]. */
    protected fun countDocsWithClass(): Int {
        val (_, docCount) = readerSumDocFreqAndDocCount(reader, classFieldName)
        if (docCount >= 0) return docCount
        val clauses = ArrayList<BooleanClause>(2)
        clauses.add(BooleanClause(WildcardQuery(classFieldName, "*"), Occur.Must))
        if (query != null) {
            clauses.add(BooleanClause(query, Occur.Must))
        }
        return countMatches(indexSearcher, BooleanQuery(clauses))
    }

    /** Tokenizes [text] across [textFieldNames] using [analyzer]. */
    protected fun tokenize(text: String): List<String> {
        val a = checkNotNull(analyzer) { "Analyzer must not be null when classifying plain text" }
        val result = ArrayList<String>()
        for (fieldName in textFieldNames) {
            for (tok in a.tokenize(fieldName, text)) {
                result.add(tok.term)
            }
        }
        return result
    }

    private fun calculateLogLikelihood(
        tokenizedText: List<String>,
        classTerm: String,
        docsWithClass: Int,
    ): Double {
        val den = getTextTermFreqForClass(classTerm) + docsWithClass
        var result = 0.0
        for (word in tokenizedText) {
            val hits = getWordFreqForClass(word, classTerm)
            val num = (hits + 1).toDouble()
            result += ln(num / den)
        }
        return result
    }

    private fun getTextTermFreqForClass(classTerm: String): Double {
        var avgNumberOfUniqueTerms = 0.0
        for (tf in textFieldNames) {
            val (numPostings, docCount) = readerSumDocFreqAndDocCount(reader, tf)
            if (docCount > 0) {
                avgNumberOfUniqueTerms += numPostings.toDouble() / docCount.toDouble()
            }
        }
        val docsWithC = readerDocFreq(reader, classFieldName, classTerm)
        return avgNumberOfUniqueTerms * docsWithC
    }

    private fun getWordFreqForClass(word: String, classTerm: String): Int {
        val subClauses = textFieldNames.map { BooleanClause(TermQuery(it, word), Occur.Should) }
        val clauses = ArrayList<BooleanClause>(3)
        clauses.add(BooleanClause(BooleanQuery(subClauses), Occur.Must))
        clauses.add(BooleanClause(TermQuery(classFieldName, classTerm), Occur.Must))
        if (query != null) {
            clauses.add(BooleanClause(query, Occur.Must))
        }
        return countMatches(indexSearcher, BooleanQuery(clauses))
    }

    /** Returns `ln(P(classTerm))` estimated from index document frequencies. */
    protected fun calculateLogPrior(classTerm: String, docsWithClassSize: Int): Double =
        ln(readerDocFreq(reader, classFieldName, classTerm).toDouble()) - ln(docsWithClassSize.toDouble())
}

/**
 * Caching variant of [SimpleNaiveBayesClassifier], matching Lucene's
 * `CachingNaiveBayesClassifier`.
 *
 * Pre-populates vocabulary statistics and lazily caches per-term class co-occurrence counts after
 * first lookup. Like Lucene's implementation, class scoring uses the smoothed log-likelihood sum
 * without adding a log-prior term.
 */
public class CachingNaiveBayesClassifier(
    reader: IndexReader,
    analyzer: Analyzer = StandardAnalyzer,
    query: Query? = null,
    classFieldName: String,
    vararg textFieldNames: String,
) : SimpleNaiveBayesClassifier(reader, analyzer, query, classFieldName, *textFieldNames) {

    private val cclasses = ArrayList<String>()
    private val termCClassHitCache = HashMap<String, MutableMap<String, Int>>()
    private val classTermFreq = HashMap<String, Double>()
    private var justCachedTerms: Boolean = true
    private var docsWithClassSize: Int = 0

    init {
        reInitCache(minTermOccurrenceInCache = 0, justCachedTerms = true)
    }

    override fun assignClassNormalizedList(inputDocument: String): List<ClassificationResult<String>> {
        val tokenizedText = tokenize(inputDocument)
        val assignedClasses = calculateLogLikelihood(tokenizedText)
        return normClassificationResults(assignedClasses)
    }

    private fun calculateLogLikelihood(tokenizedText: List<String>): List<ClassificationResult<String>> {
        val scores = DoubleArray(cclasses.size)
        for (word in tokenizedText) {
            val hitsInClasses = getWordFreqForClasses(word)
            for (idx in cclasses.indices) {
                val cclass = cclasses[idx]
                val hits = hitsInClasses[cclass] ?: 0
                val num = (hits + 1).toDouble()
                val den = classTermFreq.getValue(cclass) + docsWithClassSize
                scores[idx] += ln(num / den)
            }
        }
        return cclasses.indices.map { idx -> ClassificationResult(cclasses[idx], scores[idx]) }
    }

    private fun getWordFreqForClasses(word: String): Map<String, Int> {
        val cached = termCClassHitCache[word]
        if (cached != null && cached.isNotEmpty()) {
            return cached
        }
        val searched = HashMap<String, Int>()
        if (cached != null || !justCachedTerms) {
            for (cclass in cclasses) {
                val subClauses = textFieldNames.map { BooleanClause(TermQuery(it, word), Occur.Should) }
                val clauses = ArrayList<BooleanClause>(3)
                clauses.add(BooleanClause(BooleanQuery(subClauses), Occur.Must))
                clauses.add(BooleanClause(TermQuery(classFieldName, cclass), Occur.Must))
                if (query != null) {
                    clauses.add(BooleanClause(query, Occur.Must))
                }
                val ret = countMatches(indexSearcher, BooleanQuery(clauses))
                if (ret != 0) {
                    searched[cclass] = ret
                }
            }
            if (cached != null) {
                termCClassHitCache[word] = searched
            }
        }
        return searched
    }

    /**
     * Rebuilds the cached vocabulary skeleton for terms whose summed field document frequency is
     * strictly greater than [minTermOccurrenceInCache]. When [justCachedTerms] is `true`, terms
     * outside the cache skeleton are skipped rather than searched uncached.
     */
    public fun reInitCache(minTermOccurrenceInCache: Int = 0, justCachedTerms: Boolean = true) {
        this.justCachedTerms = justCachedTerms
        this.docsWithClassSize = countDocsWithClass()
        termCClassHitCache.clear()
        cclasses.clear()
        classTermFreq.clear()

        val frequencyMap = HashMap<String, Long>()
        for (tf in textFieldNames) {
            for (ctx in reader.leaves()) {
                val terms = ctx.reader.terms(tf) ?: continue
                val te = terms.iterator()
                while (true) {
                    val termText = te.next() ?: break
                    val freq = te.docFreq().toLong()
                    frequencyMap[termText] = (frequencyMap[termText] ?: 0L) + freq
                }
            }
        }
        for ((termText, freq) in frequencyMap) {
            if (freq > minTermOccurrenceInCache) {
                termCClassHitCache[termText] = HashMap()
            }
        }

        cclasses.addAll(readerUniqueClassTerms(reader, classFieldName))
        for (cclass in cclasses) {
            var avgNumberOfUniqueTerms = 0.0
            for (tf in textFieldNames) {
                val (numPostings, docCount) = readerSumDocFreqAndDocCount(reader, tf)
                if (docCount > 0) {
                    avgNumberOfUniqueTerms += numPostings.toDouble() / docCount.toDouble()
                }
            }
            val docsWithC = readerDocFreq(reader, classFieldName, cclass)
            classTermFreq[cclass] = avgNumberOfUniqueTerms * docsWithC
        }
    }
}

/**
 * Naive Bayes classifier computing term likelihoods and priors from [BM25Similarity] search
 * scores, matching Lucene's `BM25NBClassifier`.
 */
public class BM25NBClassifier(
    private val reader: IndexReader,
    private val analyzer: Analyzer = StandardAnalyzer,
    private val query: Query? = null,
    private val classFieldName: String,
    vararg textFieldNames: String,
) : Classifier<String> {

    private val textFieldNames: List<String> = textFieldNames.toList()
    private val indexSearcher: IndexSearcher = IndexSearcher(reader, similarity = BM25Similarity())

    override fun assignClass(text: String): ClassificationResult<String>? =
        assignClassNormalizedList(text).firstOrNull()

    override fun getClasses(text: String): List<ClassificationResult<String>> =
        assignClassNormalizedList(text).sorted()

    override fun getClasses(text: String, max: Int): List<ClassificationResult<String>> =
        getClasses(text).take(max.coerceAtLeast(0))

    private fun assignClassNormalizedList(inputDocument: String): List<ClassificationResult<String>> {
        val classTerms = readerUniqueClassTerms(reader, classFieldName)
        if (classTerms.isEmpty()) return emptyList()
        val tokenizedText = tokenize(inputDocument)
        val assignedClasses = ArrayList<ClassificationResult<String>>(classTerms.size)
        for (c in classTerms) {
            assignedClasses.add(
                ClassificationResult(
                    c,
                    calculateLogPrior(c) + calculateLogLikelihood(tokenizedText, c),
                ),
            )
        }
        return normClassificationResults(assignedClasses)
    }

    private fun tokenize(text: String): List<String> {
        val result = ArrayList<String>()
        for (fieldName in textFieldNames) {
            for (tok in analyzer.tokenize(fieldName, text)) {
                result.add(tok.term)
            }
        }
        return result
    }

    private fun calculateLogLikelihood(tokens: List<String>, classTerm: String): Double {
        var result = 0.0
        for (word in tokens) {
            result += ln(getTermProbForClass(classTerm, word))
        }
        return result
    }

    private fun getTermProbForClass(classTerm: String, word: String): Double {
        val clauses = ArrayList<BooleanClause>(textFieldNames.size + 2)
        clauses.add(BooleanClause(TermQuery(classFieldName, classTerm), Occur.Must))
        for (tf in textFieldNames) {
            clauses.add(BooleanClause(TermQuery(tf, word), Occur.Should))
        }
        if (query != null) {
            clauses.add(BooleanClause(query, Occur.Must))
        }
        val search = indexSearcher.search(BooleanQuery(clauses), topN = 1)
        return if (search.totalHits > 0) search.scoreDocs[0].score.toDouble() else 1.0
    }

    private fun calculateLogPrior(classTerm: String): Double {
        val clauses = ArrayList<BooleanClause>(2)
        clauses.add(BooleanClause(TermQuery(classFieldName, classTerm), Occur.Must))
        if (query != null) {
            clauses.add(BooleanClause(query, Occur.Must))
        }
        val topDocs = indexSearcher.search(BooleanQuery(clauses), topN = 1)
        return if (topDocs.totalHits > 0) ln(topDocs.scoreDocs[0].score.toDouble()) else 0.0
    }
}

/**
 * k-Nearest Neighbor classifier backed by [MoreLikeThis], matching Lucene's
 * `KNearestNeighborClassifier`.
 *
 * Each entry in [textFieldNames] may carry a `^boost` suffix (for example `"title^10"`). Scores of
 * the top [k] matching training documents are aggregated per class relative to the top hit score
 * and rescaled when fewer than [k] class labels are collected.
 */
public open class KNearestNeighborClassifier(
    protected val reader: IndexReader,
    similarity: Similarity? = null,
    protected val analyzer: Analyzer? = StandardAnalyzer,
    protected val query: Query? = null,
    protected val k: Int = 5,
    protected val minDocsFreq: Int = 0,
    protected val minTermFreq: Int = 0,
    protected val classFieldName: String,
    vararg textFieldNames: String,
) : Classifier<String> {

    /** Field specifications (optionally with `^boost` suffixes) used for similarity queries. */
    protected val textFieldNames: List<String> = textFieldNames.toList()

    /** Searcher bound to [reader] and configured with [similarity] (or [BM25Similarity]). */
    protected val indexSearcher: IndexSearcher =
        IndexSearcher(reader, similarity = similarity ?: BM25Similarity())

    internal fun createMoreLikeThis(fieldAnalyzer: Analyzer): MoreLikeThis {
        val mlt = MoreLikeThis(indexSearcher, fieldAnalyzer)
        mlt.fieldNames = textFieldNames
        if (minDocsFreq > 0) {
            mlt.minDocFreq = minDocsFreq
        }
        if (minTermFreq > 0) {
            mlt.minTermFreq = minTermFreq
        }
        return mlt
    }

    override fun assignClass(text: String): ClassificationResult<String>? =
        classifyFromTopDocs(knnSearch(text))

    /** Selects the highest-scoring class from [knnResults], or `null` if no results exist. */
    protected fun classifyFromTopDocs(knnResults: TopDocs): ClassificationResult<String>? {
        val assignedClasses = buildListFromTopDocs(knnResults)
        var assignedClass: ClassificationResult<String>? = null
        var maxScore = -Double.MAX_VALUE
        for (cl in assignedClasses) {
            if (cl.score > maxScore) {
                assignedClass = cl
                maxScore = cl.score
            }
        }
        return assignedClass
    }

    override fun getClasses(text: String): List<ClassificationResult<String>> =
        buildListFromTopDocs(knnSearch(text)).sorted()

    override fun getClasses(text: String, max: Int): List<ClassificationResult<String>> =
        getClasses(text).take(max.coerceAtLeast(0))

    private fun knnSearch(text: String): TopDocs {
        val a = checkNotNull(analyzer) { "Analyzer must not be null when classifying plain text" }
        val mlt = createMoreLikeThis(a)
        mlt.boost = true
        val clauses = ArrayList<BooleanClause>(textFieldNames.size + 2)
        for (spec in textFieldNames) {
            val (fieldName, boostFactor) = parseFieldSpec(spec)
            mlt.boostFactor = boostFactor
            clauses.add(BooleanClause(mlt.like(fieldName, text), Occur.Should))
            mlt.boostFactor = 1.0f
        }
        clauses.add(BooleanClause(WildcardQuery(classFieldName, "*"), Occur.Must))
        if (query != null) {
            clauses.add(BooleanClause(query, Occur.Must))
        }
        return indexSearcher.search(BooleanQuery(clauses), topN = k)
    }

    /** Aggregates class frequencies and score-weighted boosts from [topDocs]. */
    protected fun buildListFromTopDocs(topDocs: TopDocs): List<ClassificationResult<String>> {
        if (topDocs.scoreDocs.isEmpty()) return emptyList()
        val maxScore = f32(topDocs.scoreDocs[0].score.toFloat())
        val classCounts = LinkedHashMap<String, Int>()
        val classBoosts = LinkedHashMap<String, Double>()
        for (scoreDoc in topDocs.scoreDocs) {
            val storedValues = indexSearcher.storedDocument(scoreDoc.docId).getValues(classFieldName)
            val singleBoost = f32(f32(scoreDoc.score.toFloat()) / maxScore).toDouble()
            for (cl in storedValues) {
                classCounts[cl] = (classCounts[cl] ?: 0) + 1
                classBoosts[cl] = (classBoosts[cl] ?: 0.0) + singleBoost
            }
        }
        val temporaryList = ArrayList<ClassificationResult<String>>(classCounts.size)
        var sumDoc = 0
        for ((cl, count) in classCounts) {
            val normBoost = classBoosts.getValue(cl) / count.toDouble()
            temporaryList.add(ClassificationResult(cl, (count * normBoost) / k.toDouble()))
            sumDoc += count
        }
        if (sumDoc in 1 until k) {
            return temporaryList.map { cr ->
                ClassificationResult(cr.assignedClass, cr.score * k.toDouble() / sumDoc.toDouble())
            }
        }
        return temporaryList
    }
}

/**
 * Field-aware Multinomial Naive Bayes [DocumentClassifier], matching Lucene's
 * `SimpleNaiveBayesDocumentClassifier`.
 *
 * Each entry in [textFieldNames] may include a `^boost` multiplier (for example `"title^10"`) and
 * uses the corresponding analyzer from [fieldToAnalyzer] (falling back to [StandardAnalyzer]).
 */
public class SimpleNaiveBayesDocumentClassifier(
    reader: IndexReader,
    query: Query? = null,
    classFieldName: String,
    private val fieldToAnalyzer: Map<String, Analyzer>,
    vararg textFieldNames: String,
) : SimpleNaiveBayesClassifier(reader, null, query, classFieldName, *textFieldNames),
    DocumentClassifier<String> {

    private val fieldSpecs: List<Pair<String, Float>> = textFieldNames.map(::parseFieldSpec)

    override fun assignClass(document: Document): ClassificationResult<String>? {
        val assignedClasses = assignNormClasses(document)
        var assignedClass: ClassificationResult<String>? = null
        var maxScore = -Double.MAX_VALUE
        for (c in assignedClasses) {
            if (c.score > maxScore) {
                assignedClass = c
                maxScore = c.score
            }
        }
        return assignedClass
    }

    override fun getClasses(document: Document): List<ClassificationResult<String>> =
        assignNormClasses(document).sorted()

    override fun getClasses(document: Document, max: Int): List<ClassificationResult<String>> =
        getClasses(document).take(max.coerceAtLeast(0))

    private fun assignNormClasses(inputDocument: Document): List<ClassificationResult<String>> {
        val classTerms = readerUniqueClassTerms(reader, classFieldName)
        if (classTerms.isEmpty()) return emptyList()

        val fieldToTokens = LinkedHashMap<String, List<List<String>>>()
        for ((fieldName, _) in fieldSpecs) {
            val fieldAnalyzer = fieldToAnalyzer[fieldName] ?: StandardAnalyzer
            val values = inputDocument.getValues(fieldName)
            val tokenizedValues = values.map { value ->
                fieldAnalyzer.tokenize(fieldName, value).map { it.term }
            }
            fieldToTokens[fieldName] = tokenizedValues
        }

        val docsWithClassSize = countDocsWithClass()
        val assignedClasses = ArrayList<ClassificationResult<String>>(classTerms.size)
        for (classTerm in classTerms) {
            var classScore = 0.0
            for ((fieldName, boost) in fieldSpecs) {
                val tokensList = fieldToTokens[fieldName].orEmpty()
                var fieldScore = 0.0
                for (tokens in tokensList) {
                    val logLik = if (tokens.isEmpty()) {
                        0.0
                    } else {
                        calculateFieldLogLikelihood(tokens, fieldName, classTerm, docsWithClassSize)
                    }
                    fieldScore += calculateLogPrior(classTerm, docsWithClassSize) + logLik * boost
                }
                classScore += fieldScore
            }
            assignedClasses.add(ClassificationResult(classTerm, classScore))
        }
        return normClassificationResults(assignedClasses)
    }

    private fun calculateFieldLogLikelihood(
        tokens: List<String>,
        fieldName: String,
        classTerm: String,
        docsWithClass: Int,
    ): Double {
        val den = getFieldTextTermFreqForClass(classTerm, fieldName) + docsWithClass
        var result = 0.0
        for (word in tokens) {
            val hits = getFieldWordFreqForClass(word, fieldName, classTerm)
            val num = (hits + 1).toDouble()
            result += ln(num / den)
        }
        return result / tokens.size.toDouble()
    }

    private fun getFieldTextTermFreqForClass(classTerm: String, fieldName: String): Double {
        val (numPostings, docCount) = readerSumDocFreqAndDocCount(reader, fieldName)
        val avgNumberOfUniqueTerms = if (docCount > 0) numPostings.toDouble() / docCount.toDouble() else 0.0
        val docsWithC = readerDocFreq(reader, classFieldName, classTerm)
        return avgNumberOfUniqueTerms * docsWithC
    }

    private fun getFieldWordFreqForClass(word: String, fieldName: String, classTerm: String): Int {
        val subQuery = BooleanQuery(listOf(BooleanClause(TermQuery(fieldName, word), Occur.Should)))
        val clauses = ArrayList<BooleanClause>(3)
        clauses.add(BooleanClause(subQuery, Occur.Must))
        clauses.add(BooleanClause(TermQuery(classFieldName, classTerm), Occur.Must))
        if (query != null) {
            clauses.add(BooleanClause(query, Occur.Must))
        }
        return countMatches(indexSearcher, BooleanQuery(clauses))
    }
}

/**
 * Field-aware k-Nearest Neighbor [DocumentClassifier], matching Lucene's
 * `KNearestNeighborDocumentClassifier`.
 */
public class KNearestNeighborDocumentClassifier(
    reader: IndexReader,
    similarity: Similarity? = null,
    query: Query? = null,
    k: Int = 5,
    minDocsFreq: Int = 0,
    minTermFreq: Int = 0,
    classFieldName: String,
    private val fieldToAnalyzer: Map<String, Analyzer>,
    vararg textFieldNames: String,
) : KNearestNeighborClassifier(
    reader = reader,
    similarity = similarity,
    analyzer = null,
    query = query,
    k = k,
    minDocsFreq = minDocsFreq,
    minTermFreq = minTermFreq,
    classFieldName = classFieldName,
    *textFieldNames,
), DocumentClassifier<String> {

    private val fieldSpecs: List<Pair<String, Float>> = textFieldNames.map(::parseFieldSpec)

    override fun assignClass(document: Document): ClassificationResult<String>? =
        classifyFromTopDocs(knnSearch(document))

    override fun getClasses(document: Document): List<ClassificationResult<String>> =
        buildListFromTopDocs(knnSearch(document)).sorted()

    override fun getClasses(document: Document, max: Int): List<ClassificationResult<String>> =
        getClasses(document).take(max.coerceAtLeast(0))

    private fun knnSearch(document: Document): TopDocs {
        val clauses = ArrayList<BooleanClause>()
        for ((fieldName, boostFactor) in fieldSpecs) {
            val fieldAnalyzer = fieldToAnalyzer[fieldName] ?: StandardAnalyzer
            val mlt = createMoreLikeThis(fieldAnalyzer)
            mlt.boost = true
            mlt.boostFactor = boostFactor
            for (fieldContent in document.getValues(fieldName)) {
                clauses.add(BooleanClause(mlt.like(fieldName, fieldContent), Occur.Should))
            }
        }
        clauses.add(BooleanClause(WildcardQuery(classFieldName, "*"), Occur.Must))
        if (query != null) {
            clauses.add(BooleanClause(query, Occur.Must))
        }
        return indexSearcher.search(BooleanQuery(clauses), topN = k)
    }
}

/**
 * Evaluates a [Classifier] over labeled documents in an [IndexReader] and builds a
 * [ConfusionMatrix], matching Lucene's `ConfusionMatrixGenerator`.
 */
public object ConfusionMatrixGenerator {
    /**
     * Evaluates [classifier] against every document in [reader] having stored values for
     * [classFieldName] and [textFieldName].
     */
    public fun <T> getConfusionMatrix(
        reader: IndexReader,
        classifier: Classifier<T>,
        classFieldName: String,
        textFieldName: String,
    ): ConfusionMatrix {
        val counts = LinkedHashMap<String, MutableMap<String, Long>>()
        val indexSearcher = IndexSearcher(reader)
        val rangeQuery = TermRangeQuery(
            field = classFieldName,
            lowerTerm = null,
            upperTerm = null,
            includeLower = true,
            includeUpper = true,
        )
        val topDocs = indexSearcher.search(rangeQuery, topN = maxOf(1, reader.maxDoc))
        var counter = 0
        var classificationMillis = 0L
        for (scoreDoc in topDocs.scoreDocs) {
            val doc = indexSearcher.storedDocument(scoreDoc.docId)
            val correctAnswers = doc.getValues(classFieldName).sorted()
            val text = doc.get(textFieldName)
            if (correctAnswers.isNotEmpty() && text != null) {
                val started = kotlin.time.TimeSource.Monotonic.markNow()
                val result = classifier.assignClass(text)
                classificationMillis += started.elapsedNow().inWholeMilliseconds
                val assignedClass = result?.assignedClass
                if (assignedClass != null) {
                    counter++
                    val classified = assignedClass.toString()
                    val correctAnswer = if (classified in correctAnswers) classified else correctAnswers[0]
                    val row = counts.getOrPut(correctAnswer) { LinkedHashMap() }
                    row[classified] = (row[classified] ?: 0L) + 1L
                }
            }
        }
        val frozen = counts.mapValues { (_, row) -> row.toMap() }
        val avgMillis = if (counter == 0) 0.0 else classificationMillis.toDouble() / counter
        return ConfusionMatrix(frozen, counter, avgMillis)
    }
}

/**
 * Confusion matrix and derived precision, recall, F1, and accuracy metrics produced by
 * [ConfusionMatrixGenerator.getConfusionMatrix].
 */
public class ConfusionMatrix internal constructor(
    /** Mapping of expected class label -> predicted class label -> document count. */
    public val linearizedMatrix: Map<String, Map<String, Long>>,
    /** Total number of labeled documents evaluated. */
    public val numberOfEvaluatedDocs: Int,
    private val avgClassificationTime: Double = 0.0,
) {
    /** Average milliseconds the classifier spent per evaluated document, like Lucene's `getAvgClassificationTime`. */
    public fun getAvgClassificationTime(): Double = avgClassificationTime

    private var accuracy: Double = -1.0

    /** Precision (`TP / (TP + FP)`) for class [klass]. */
    public fun getPrecision(klass: String): Double {
        val classifications = linearizedMatrix[klass]
        var tp = 0.0
        var den = 0.0
        if (classifications != null) {
            for ((predicted, count) in classifications) {
                if (klass == predicted) tp += count.toDouble()
            }
            for (row in linearizedMatrix.values) {
                val count = row[klass]
                if (count != null) den += count.toDouble()
            }
        }
        return if (tp > 0.0) tp / den else 0.0
    }

    /** Recall (`TP / (TP + FN)`) for class [klass]. */
    public fun getRecall(klass: String): Double {
        val classifications = linearizedMatrix[klass]
        var tp = 0.0
        var fn = 0.0
        if (classifications != null) {
            for ((predicted, count) in classifications) {
                if (klass == predicted) tp += count.toDouble() else fn += count.toDouble()
            }
        }
        return if (tp + fn > 0.0) tp / (tp + fn) else 0.0
    }

    /** Harmonic mean of precision and recall for class [klass]. */
    public fun getF1Measure(klass: String): Double {
        val recall = getRecall(klass)
        val precision = getPrecision(klass)
        return if (precision > 0.0 && recall > 0.0) {
            2.0 * precision * recall / (precision + recall)
        } else {
            0.0
        }
    }

    /** Macro-averaged F1 computed from macro [getPrecision] and macro [getRecall]. */
    public fun getF1Measure(): Double {
        val recall = getRecall()
        val precision = getPrecision()
        return if (precision > 0.0 && recall > 0.0) {
            2.0 * precision * recall / (precision + recall)
        } else {
            0.0
        }
    }

    /**
     * Overall accuracy computed using Lucene `ConfusionMatrix.getAccuracy()` formula over the
     * linearized matrix.
     */
    public fun getAccuracy(): Double {
        if (accuracy == -1.0) {
            var tp = 0.0
            var tn = 0.0
            var tfp = 0.0
            var fn = 0.0
            for ((klass, row) in linearizedMatrix) {
                for ((predicted, count) in row) {
                    if (klass == predicted) tp += count.toDouble() else fn += count.toDouble()
                }
                for (values in linearizedMatrix.values) {
                    val v = values[klass]
                    if (v != null) tfp += v.toDouble() else tn += 1.0
                }
            }
            val den = tfp + fn + tn
            accuracy = if (den > 0.0) (tp + tn) / den else 0.0
        }
        return accuracy
    }

    /** Macro-averaged precision across all classes in [linearizedMatrix]. */
    public fun getPrecision(): Double {
        if (linearizedMatrix.isEmpty()) return 0.0
        var p = 0.0
        for (klass in linearizedMatrix.keys) {
            p += getPrecision(klass)
        }
        return p / linearizedMatrix.size.toDouble()
    }

    /** Macro-averaged recall across all classes in [linearizedMatrix]. */
    public fun getRecall(): Double {
        if (linearizedMatrix.isEmpty()) return 0.0
        var r = 0.0
        for (klass in linearizedMatrix.keys) {
            r += getRecall(klass)
        }
        return r / linearizedMatrix.size.toDouble()
    }

    override fun toString(): String =
        "ConfusionMatrix(linearizedMatrix=$linearizedMatrix, numberOfEvaluatedDocs=$numberOfEvaluatedDocs)"
}

/**
 * Perceptron-based binary [Classifier] computing term weights via per-document term frequencies and
 * batch weight updates against corpus bias, matching Apache Lucene's `BooleanPerceptronClassifier`.
 */
public class BooleanPerceptronClassifier(
    indexReader: IndexReader,
    private val analyzer: Analyzer = StandardAnalyzer,
    query: Query? = null,
    batchSize: Int = 1,
    bias: Double? = null,
    classFieldName: String,
    private val textFieldName: String,
) : Classifier<Boolean> {

    private val bias: Double
    private var weights: HashMap<String, Long>

    init {
        require(batchSize > 0) { "batchSize must be > 0 (got $batchSize)" }
        val termTotalFreqs = LinkedHashMap<String, Long>()
        var sumTotalTermFreq = 0L
        var docCount = 0
        var seenTerms = false
        for (ctx in indexReader.leaves()) {
            val terms = ctx.reader.terms(textFieldName) ?: continue
            seenTerms = true
            val s = terms.sumTotalTermFreq()
            if (s >= 0L) sumTotalTermFreq += s
            val dc = terms.docCount()
            if (dc >= 0) docCount += dc
            val te = terms.iterator()
            while (true) {
                val t = te.next() ?: break
                val ttf = te.totalTermFreq()
                if (ttf >= 0L) {
                    termTotalFreqs[t] = (termTotalFreqs[t] ?: 0L) + ttf
                }
            }
        }
        check(seenTerms) { "terms must be available for field $textFieldName" }

        this.bias = if (bias == null || bias == 0.0) {
            check(docCount > 0 && sumTotalTermFreq >= 0L) {
                "bias cannot be assigned since term statistics for field $textFieldName do not exist"
            }
            sumTotalTermFreq.toDouble() / docCount.toDouble()
        } else {
            bias
        }

        val workingWeights = HashMap<String, Double>(termTotalFreqs.size * 2)
        for ((t, ttf) in termTotalFreqs) {
            workingWeights[t] = ttf.toDouble()
        }
        this.weights = workingWeights.mapValuesTo(HashMap(workingWeights.size * 2)) { it.value.toLong() }

        val clauses = ArrayList<BooleanClause>(2)
        clauses.add(BooleanClause(WildcardQuery(classFieldName, "*"), Occur.Must))
        if (query != null) {
            clauses.add(BooleanClause(query, Occur.Must))
        }
        val trainQuery = BooleanQuery(clauses)
        val searcher = IndexSearcher(indexReader)
        var batchCount = 0
        val topDocs = searcher.search(trainQuery, topN = indexReader.maxDoc.coerceAtLeast(1))
        for (sd in topDocs.scoreDocs) {
            val doc = searcher.storedDocument(sd.docId)
            val textVal = doc.fields.firstOrNull { it.name == textFieldName }?.value
            val classVal = doc.fields.firstOrNull { it.name == classFieldName }?.value
            if (textVal != null && classVal != null) {
                val assigned = assignClass(textVal).assignedClass
                val correct = classVal.equals("true", ignoreCase = true)
                val modifier = when {
                    correct == assigned -> 0.0
                    correct -> 1.0
                    else -> -1.0
                }
                if (modifier != 0.0) {
                    val tfInDoc = HashMap<String, Long>()
                    for (tok in analyzer.tokenize(textFieldName, textVal)) {
                        tfInDoc[tok.term] = (tfInDoc[tok.term] ?: 0L) + 1L
                    }
                    for ((term, tf) in tfInDoc) {
                        val prev = this.weights[term]
                        workingWeights[term] = if (prev == null) 0.0 else maxOf(0.0, prev + modifier * tf)
                    }
                    if (batchCount % batchSize == 0) {
                        this.weights = workingWeights.mapValuesTo(HashMap(workingWeights.size * 2)) { it.value.toLong() }
                    }
                }
                batchCount++
            }
        }
    }

    override fun assignClass(text: String): ClassificationResult<Boolean> {
        var output = 0L
        for (tok in analyzer.tokenize(textFieldName, text)) {
            output += weights[tok.term] ?: 0L
        }
        val score = 1.0 - exp(-1.0 * abs(bias - output.toDouble()) / bias)
        return ClassificationResult(output >= bias, score)
    }

    override fun getClasses(text: String): List<ClassificationResult<Boolean>> = emptyList()

    override fun getClasses(text: String, max: Int): List<ClassificationResult<Boolean>> = emptyList()
}

internal data class FuzzyFieldVal(
    val fieldName: String,
    val maxEdits: Int,
    val prefixLength: Int,
    val queryString: String?,
)

private data class FuzzyScoreTerm(
    val field: String,
    val term: String,
    var score: Float,
    val sourceField: String,
    val sourceTerm: String,
)

private fun buildFuzzyExpandedQuery(
    reader: IndexReader,
    analyzer: Analyzer,
    fieldVals: List<FuzzyFieldVal>,
    maxNumTerms: Int,
    maxVariantsPerTerm: Int,
    ignoreTF: Boolean,
    returnMatchNoDocsWhenEmpty: Boolean,
): Query {
    val corpusNumDocs = reader.numDocs
    val allTerms = ArrayList<FuzzyScoreTerm>()

    for (fv in fieldVals) {
        val qs = fv.queryString ?: continue
        val fieldTermDfs = HashMap<String, Int>()
        for (ctx in reader.leaves()) {
            val terms = ctx.reader.terms(fv.fieldName) ?: continue
            val te = terms.iterator()
            while (true) {
                val t = te.next() ?: break
                fieldTermDfs[t] = (fieldTermDfs[t] ?: 0) + te.docFreq()
            }
        }
        if (fieldTermDfs.isEmpty()) continue

        val seenSourceTerms = HashSet<String>()
        for (tok in analyzer.tokenize(fv.fieldName, qs)) {
            val sourceTerm = tok.term
            if (!seenSourceTerms.add(sourceTerm)) continue
            val qcp = sourceTerm.toCodePoints()
            val variants = ArrayList<FuzzyScoreTerm>()
            var numVariants = 0
            var totalVariantDocFreqs = 0

            for ((cand, candDf) in fieldTermDfs) {
                val ed = fuzzyEditDistance(qcp, cand, fv.maxEdits, fv.prefixLength, transpositions = true)
                if (ed >= 0) {
                    val boost = fuzzySimilarityBoost(qcp.size, cand.toCodePoints().size, ed)
                    if (!boost.isNaN()) {
                        numVariants++
                        totalVariantDocFreqs += candDf
                        variants += FuzzyScoreTerm(fv.fieldName, cand, boost, fv.fieldName, sourceTerm)
                    }
                }
            }
            if (variants.isEmpty()) continue

            variants.sortWith { a, b ->
                val cmp = b.score.compareTo(a.score)
                if (cmp != 0) cmp else compareUnsignedUtf8(a.term, b.term)
            }
            val keptVariants = if (variants.size > maxVariantsPerTerm) variants.subList(0, maxVariantsPerTerm) else variants

            var df = fieldTermDfs[sourceTerm] ?: 0
            if (df == 0) df = totalVariantDocFreqs / numVariants
            val idf = f32((ln((corpusNumDocs + 1) / (df + 1).toDouble()) + 1.0).toFloat())
            for (st in keptVariants) {
                st.score = f32(f32(st.score * st.score) * idf)
                allTerms += st
            }
        }
    }

    if (allTerms.isEmpty()) {
        return if (returnMatchNoDocsWhenEmpty) MatchNoDocsQuery else BooleanQuery(emptyList())
    }
    allTerms.sortWith { a, b ->
        val cmp = b.score.compareTo(a.score)
        if (cmp != 0) cmp else compareUnsignedUtf8(a.term, b.term)
    }
    val selected = if (allTerms.size > maxNumTerms) allTerms.subList(0, maxNumTerms) else allTerms

    val bySource = LinkedHashMap<Pair<String, String>, ArrayList<FuzzyScoreTerm>>()
    for (st in selected) {
        bySource.getOrPut(st.sourceField to st.sourceTerm) { ArrayList() }.add(st)
    }

    fun leafTermQuery(field: String, term: String): Query {
        val tq = TermQuery(field, term)
        return if (ignoreTF) ConstantScoreQuery(tq) else tq
    }

    val outerClauses = ArrayList<BooleanClause>(bySource.size)
    for (group in bySource.values) {
        if (group.size == 1) {
            val st = group[0]
            outerClauses.add(BooleanClause(BoostQuery(leafTermQuery(st.field, st.term), st.score), Occur.Should))
        } else {
            val inner = group.map { st ->
                BooleanClause(BoostQuery(leafTermQuery(st.field, st.term), st.score), Occur.Should)
            }
            outerClauses.add(BooleanClause(BooleanQuery(inner), Occur.Should))
        }
    }
    return BooleanQuery(outerClauses)
}

/**
 * Fuzzifies analyzed terms across one or more fields and selects the top [maxNumTerms]
 * differentiating variants weighted by classic IDF and fuzzy edit similarity, matching Apache
 * Lucene's `org.apache.lucene.sandbox.queries.FuzzyLikeThisQuery`.
 */
public class FuzzyLikeThisQuery(
    /** Maximum number of fuzzy variant clauses retained when rewritten. */
    public val maxNumTerms: Int = DEFAULT_MAX_NUM_TERMS,
    /** Analyzer used to tokenize added query strings. */
    public val analyzer: Analyzer = StandardAnalyzer,
) : Query {
    /** Scores as the boolean query it rewrites to. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.createWeight(rewrite(searcher), scoreMode, boost)


    init {
        require(maxNumTerms >= 0) { "maxNumTerms must be >= 0 (got: $maxNumTerms)" }
    }

    private val fieldVals: ArrayList<FuzzyFieldVal> = ArrayList()

    /** When `true`, rewritten leaf term clauses use [ConstantScoreQuery] to ignore term frequency. */
    public var ignoreTF: Boolean = false

    /**
     * Adds [queryString] to be expanded on [fieldName] with edit distance [minSimilarity] (`0`, `1`,
     * or `2`) and required common prefix length [prefixLength].
     */
    public fun addTerms(
        queryString: String?,
        fieldName: String,
        minSimilarity: Float = MAX_SUPPORTED_DISTANCE.toFloat(),
        prefixLength: Int = 0,
    ) {
        val maxEdits = minSimilarity.toInt()
        require(maxEdits.toFloat() == minSimilarity && maxEdits in 0..MAX_SUPPORTED_DISTANCE) {
            "minSimilarity must integer value between 0 and $MAX_SUPPORTED_DISTANCE, inclusive; got $minSimilarity"
        }
        require(prefixLength >= 0) { "prefixLength must be >= 0 (got: $prefixLength)" }
        fieldVals.add(FuzzyFieldVal(fieldName, maxEdits, prefixLength, queryString))
    }

    /** Rewrites this query against [searcher]'s index reader into a scored [BooleanQuery]. */
    override fun rewrite(searcher: IndexSearcher): Query = rewrite(searcher.reader)

    /** Rewrites this query against [reader] into a scored [BooleanQuery]. */
    public fun rewrite(reader: IndexReader): Query = buildFuzzyExpandedQuery(
        reader = reader,
        analyzer = analyzer,
        fieldVals = fieldVals,
        maxNumTerms = maxNumTerms,
        maxVariantsPerTerm = MAX_VARIANTS_PER_TERM,
        ignoreTF = ignoreTF,
        returnMatchNoDocsWhenEmpty = false,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FuzzyLikeThisQuery) return false
        return analyzer == other.analyzer &&
            fieldVals == other.fieldVals &&
            ignoreTF == other.ignoreTF &&
            maxNumTerms == other.maxNumTerms
    }

    override fun hashCode(): Int {
        var result = analyzer.hashCode()
        result = 31 * result + fieldVals.hashCode()
        result = 31 * result + ignoreTF.hashCode()
        result = 31 * result + maxNumTerms
        return result
    }

    override fun toString(): String = "FuzzyLikeThisQuery(maxNumTerms=$maxNumTerms, ignoreTF=$ignoreTF, fields=${fieldVals.size})"

    public companion object {
        private const val MAX_VARIANTS_PER_TERM: Int = 50
        private const val MAX_SUPPORTED_DISTANCE: Int = 2
        private const val DEFAULT_MAX_NUM_TERMS: Int = 50
    }
}

/**
 * Simplification of `FuzzyLikeThisQuery` used by [KNearestFuzzyClassifier], matching Apache
 * Lucene's `NearestFuzzyQuery`.
 */
public class NearestFuzzyQuery(
    private val analyzer: Analyzer = StandardAnalyzer,
) : Query {
    private val fieldVals = ArrayList<FuzzyFieldVal>()

    /** Adds [queryString] analyzed against [fieldName] for fuzzy variant expansion. */
    public fun addTerms(queryString: String, fieldName: String) {
        fieldVals.add(FuzzyFieldVal(fieldName, MAX_EDITS, PREFIX_LENGTH, queryString))
    }

    /** Rewrites accumulated fuzzy query clauses into a scored [BooleanQuery] against [reader]. */
    public fun rewrite(reader: IndexReader): Query = buildFuzzyExpandedQuery(
        reader = reader,
        analyzer = analyzer,
        fieldVals = fieldVals,
        maxNumTerms = MAX_NUM_TERMS,
        maxVariantsPerTerm = MAX_VARIANTS_PER_TERM,
        ignoreTF = false,
        returnMatchNoDocsWhenEmpty = true,
    )

    /** Rewrites against the searcher's reader, as Lucene's `NearestFuzzyQuery.rewrite(IndexSearcher)` does. */
    override fun rewrite(searcher: IndexSearcher): Query = rewrite(searcher.reader)

    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.createWeight(rewrite(searcher), scoreMode, boost)

    /** Visits this query as a leaf, as Lucene's `NearestFuzzyQuery.visit` does. */
    override fun visit(visitor: QueryVisitor): Unit = visitor.visitLeaf(this)

    private companion object {
        const val MAX_VARIANTS_PER_TERM = 50
        const val MAX_EDITS = 1
        const val PREFIX_LENGTH = 2
        const val MAX_NUM_TERMS = 300
    }
}

/**
 * k-Nearest Neighbor classifier backed by [NearestFuzzyQuery], matching Apache Lucene's
 * `KNearestFuzzyClassifier`.
 */
public class KNearestFuzzyClassifier(
    private val indexReader: IndexReader,
    similarity: Similarity? = null,
    private val analyzer: Analyzer = StandardAnalyzer,
    private val query: Query? = null,
    private val k: Int = 10,
    private val classFieldName: String,
    vararg textFieldNames: String,
) : Classifier<String> {

    /** Field names inspected for fuzzy nearest-neighbor classification. */
    public val textFieldNames: List<String> = textFieldNames.toList()

    /** Searcher used to execute fuzzy nearest-neighbor queries. */
    public val indexSearcher: IndexSearcher =
        IndexSearcher(indexReader, similarity = similarity ?: BM25Similarity())

    override fun assignClass(text: String): ClassificationResult<String>? {
        val classes = buildListFromTopDocs(knnSearch(text))
        var best: ClassificationResult<String>? = null
        var maxScore = -Double.MAX_VALUE
        for (c in classes) {
            if (c.score > maxScore) {
                best = c
                maxScore = c.score
            }
        }
        return best
    }

    override fun getClasses(text: String): List<ClassificationResult<String>> =
        buildListFromTopDocs(knnSearch(text)).sorted()

    override fun getClasses(text: String, max: Int): List<ClassificationResult<String>> =
        getClasses(text).take(max)

    private fun knnSearch(text: String): TopDocs {
        val fuzzyQuery = NearestFuzzyQuery(analyzer)
        for (field in textFieldNames) {
            fuzzyQuery.addTerms(text, field)
        }
        val rewritten = fuzzyQuery.rewrite(indexReader)
        val clauses = ArrayList<BooleanClause>(3)
        clauses.add(BooleanClause(rewritten, Occur.Must))
        clauses.add(BooleanClause(WildcardQuery(classFieldName, "*"), Occur.Must))
        if (query != null) {
            clauses.add(BooleanClause(query, Occur.Must))
        }
        return indexSearcher.search(BooleanQuery(clauses), topN = k)
    }

    private fun buildListFromTopDocs(topDocs: TopDocs): List<ClassificationResult<String>> {
        if (topDocs.totalHits == 0 || topDocs.scoreDocs.isEmpty()) return emptyList()
        val classCounts = LinkedHashMap<String, Int>()
        val classBoosts = LinkedHashMap<String, Double>()
        val maxScore = topDocs.scoreDocs[0].score.toFloat()
        for (sd in topDocs.scoreDocs) {
            val doc = indexSearcher.storedDocument(sd.docId)
            val classVal = doc.fields.firstOrNull { it.name == classFieldName }?.value ?: continue
            classCounts[classVal] = (classCounts[classVal] ?: 0) + 1
            val singleBoost = if (maxScore == 0f) 0.0 else sd.score / maxScore.toDouble()
            classBoosts[classVal] = (classBoosts[classVal] ?: 0.0) + singleBoost
        }
        val temp = ArrayList<ClassificationResult<String>>(classCounts.size)
        var sumDocs = 0
        for ((klass, count) in classCounts) {
            val normBoost = classBoosts.getValue(klass) / count.toDouble()
            temp.add(ClassificationResult(klass, (count.toDouble() * normBoost) / k.toDouble()))
            sumDocs += count
        }
        return if (sumDocs < k && sumDocs > 0) {
            temp.map { cr -> ClassificationResult(cr.assignedClass, cr.score * k.toDouble() / sumDocs.toDouble()) }
        } else {
            temp
        }
    }

    override fun toString(): String =
        "KNearestFuzzyClassifier(textFieldNames=$textFieldNames, classFieldName='$classFieldName', k=$k, query=$query)"
}

/**
 * Partitioned training, test, and cross-validation documents returned by [DatasetSplitter.split].
 */
public data class DatasetSplit(
    public val training: List<Document>,
    public val test: List<Document>,
    public val crossValidation: List<Document>,
)

/**
 * Splits an indexed dataset stratified by class label into training, test, and cross-validation sets,
 * matching Apache Lucene's `DatasetSplitter`.
 */
public class DatasetSplitter(
    public val testRatio: Double,
    public val crossValidationRatio: Double,
) {
    init {
        require(testRatio in 0.0..1.0) { "testRatio must be in [0.0, 1.0] (got $testRatio)" }
        require(crossValidationRatio in 0.0..1.0) {
            "crossValidationRatio must be in [0.0, 1.0] (got $crossValidationRatio)"
        }
        require(testRatio + crossValidationRatio <= 1.0) {
            "testRatio + crossValidationRatio must be <= 1.0 (got ${testRatio + crossValidationRatio})"
        }
    }

    /**
     * Splits live documents from [originalIndex] grouped by [classFieldName] (keeping only
     * [fieldNames] when non-null, or all stored fields when `null`).
     */
    public fun split(
        originalIndex: IndexReader,
        classFieldName: String,
        fieldNames: List<String>? = null,
    ): DatasetSplit {
        val allowedFields = fieldNames?.toSet()
        val searcher = IndexSearcher(originalIndex)
        val groups = LinkedHashMap<String, ArrayList<Int>>()

        for (ctx in originalIndex.leaves()) {
            val live = ctx.reader.liveDocs
            val sortedDv = ctx.reader.sortedDocValues(classFieldName)
            val sortedSetDv = if (sortedDv == null) ctx.reader.sortedSetDocValues(classFieldName) else null
            for (local in 0 until ctx.reader.maxDoc) {
                if (live != null && !live.get(local)) continue
                val globalDoc = ctx.docBase + local
                val klass = when {
                    sortedDv != null && sortedDv.advanceExact(local) -> sortedDv.stringValue()
                    sortedSetDv != null && sortedSetDv.advanceExact(local) -> sortedSetDv.stringValues().firstOrNull()
                    else -> null
                } ?: searcher.storedDocument(globalDoc).fields.firstOrNull { it.name == classFieldName }?.value
                if (klass != null) {
                    groups.getOrPut(klass) { ArrayList() }.add(globalDoc)
                }
            }
        }

        val training = ArrayList<Document>()
        val test = ArrayList<Document>()
        val crossValidation = ArrayList<Document>()
        var b = 0

        for (docIds in groups.values) {
            val totalHits = docIds.size
            val testSize = totalHits * testRatio
            var tc = 0
            val cvSize = totalHits * crossValidationRatio
            var cvc = 0
            for (docId in docIds) {
                val srcDoc = searcher.storedDocument(docId)
                val newFields = ArrayList<Field>(srcDoc.fields.size + 1)
                for (entry in srcDoc.fields) {
                    if (allowedFields != null && entry.name !in allowedFields) continue
                    val strVal = entry.value
                    newFields += TextField(entry.name, strVal, stored = true)
                    if (entry.name == classFieldName) {
                        newFields += SortedDocValuesField(entry.name, strVal)
                    }
                }
                val doc = Document(newFields)
                if (b % 2 == 0 && tc < testSize) {
                    test += doc
                    tc++
                } else if (cvc < cvSize) {
                    crossValidation += doc
                    cvc++
                } else {
                    training += doc
                }
                b++
            }
        }
        return DatasetSplit(training = training, test = test, crossValidation = crossValidation)
    }

    /**
     * Splits live documents from [originalIndex] directly into [trainingIndex], [testIndex], and
     * [crossValidationIndex].
     */
    public fun split(
        originalIndex: IndexReader,
        trainingIndex: InMemoryIndex,
        testIndex: InMemoryIndex,
        crossValidationIndex: InMemoryIndex,
        classFieldName: String,
        fieldNames: List<String>? = null,
    ) {
        val result = split(originalIndex, classFieldName, fieldNames)
        for (doc in result.training) trainingIndex.addDocument(doc)
        for (doc in result.test) testIndex.addDocument(doc)
        for (doc in result.crossValidation) crossValidationIndex.addDocument(doc)
    }
}

/**
 * Utilities for converting indexed [Terms] term-vector dictionaries into local-frequency `Double`
 * feature vectors, matching Apache Lucene's `DocToDoubleVectorUtils`.
 */
public object DocToDoubleVectorUtils {
    /**
     * Converts [docTerms] to a sparse local-frequency vector aligned to [fieldTerms]'s vocabulary,
     * or returns `null` when [docTerms] is `null` or [fieldTerms] has unknown size (`< 0`).
     */
    public fun toSparseLocalFreqDoubleArray(docTerms: Terms?, fieldTerms: Terms): DoubleArray? {
        if (docTerms == null || fieldTerms.size() < 0L) return null
        val freqVector = DoubleArray(fieldTerms.size().toInt())
        val fieldTermsEnum = fieldTerms.iterator()
        var docTermsEnum = docTerms.iterator()
        var i = 0
        while (true) {
            val term = fieldTermsEnum.next() ?: break
            val status = docTermsEnum.seekCeil(term)
            if (status == SeekStatus.END) {
                docTermsEnum = docTerms.iterator()
            }
            freqVector[i++] = if (status == SeekStatus.FOUND) docTermsEnum.totalTermFreq().toDouble() else 0.0
        }
        return freqVector
    }

    /**
     * Converts [docTerms] to a dense local-frequency vector covering only the terms present in
     * [docTerms], or returns `null` when [docTerms] is `null`.
     */
    public fun toDenseLocalFreqDoubleArray(docTerms: Terms?): DoubleArray? {
        if (docTerms == null) return null
        val freqVector = DoubleArray(docTerms.size().toInt())
        val docTermsEnum = docTerms.iterator()
        var i = 0
        while (docTermsEnum.next() != null) {
            freqVector[i++] = docTermsEnum.totalTermFreq().toDouble()
        }
        return freqVector
    }
}
