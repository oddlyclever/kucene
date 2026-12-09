package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.IOBooleanSupplier
import com.oddlyclever.kucene.store.IOSupplier
import com.oddlyclever.kucene.store.Unwrappable
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FilterDocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.Impact
import com.oddlyclever.kucene.store.index.Impacts
import com.oddlyclever.kucene.store.index.ImpactsSource
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.TwoPhaseIterator
import kotlin.math.max
import kotlin.math.min

/**
 * Total hit count summary combining an exact or lower-bound [value] and [relation], matching
 * Apache Lucene's `org.apache.lucene.search.TotalHits`.
 */
public data class TotalHits(
    public val value: Long,
    public val relation: Relation,
) {
    /** Alias for [TotalHitsRelation] matching `TotalHits.Relation`. */
    public typealias Relation = TotalHitsRelation

    override fun toString(): String =
        "$value${if (relation == TotalHitsRelation.EqualTo) "" else "+"} hits"
}

/**
 * Base iterator and score provider for a query over one leaf segment, matching Apache Lucene's
 * `org.apache.lucene.search.Scorer`.
 */
public abstract class Scorer : Scorable() {
    /** Returns the document ID of the current document, or `-1` / [DocIdSetIterator.NO_MORE_DOCS]. */
    public abstract fun docID(): Int

    /** Returns the [DocIdSetIterator] enumerating candidate or matching documents. */
    public abstract fun iterator(): DocIdSetIterator

    /** Optional two-phase confirmation iterator (`null` when exact). */
    public open fun twoPhaseIterator(): TwoPhaseIterator? = null

    /** Advances shallowly to block boundary covering [target] and returns inclusive max doc bound. */
    public open fun advanceShallow(target: Int): Int = DocIdSetIterator.NO_MORE_DOCS

    /** Returns maximum possible score for documents up to [upTo]. */
    public open fun getMaxScore(upTo: Int): Float = Float.POSITIVE_INFINITY

    /** Sets a minimum competitive score threshold used by dynamic pruning scorers. */
    public open fun setMinCompetitiveScoreValue(minScore: Float) {
        minCompetitiveScore = minScore
    }

    /** Batches doc IDs and scores up to [upTo] into [buffer], filtering by [acceptDocs]. */
    public open fun nextDocsAndScores(
        upTo: Int,
        acceptDocs: Bits?,
        buffer: DocAndFloatFeatureBuffer,
    ) {
        buffer.growNoCopy(64)
        var size = 0
        val it = iterator()
        var doc = docID()
        if (doc < 0) doc = it.nextDoc()
        while (doc < upTo && size < 64) {
            if (acceptDocs == null || acceptDocs.get(doc)) {
                buffer.docs[size] = doc
                buffer.features[size] = score()
                size++
            }
            doc = it.nextDoc()
        }
        buffer.size = size
    }
}

/**
 * Callback consuming primitive `int` doc IDs, matching Apache Lucene's
 * `org.apache.lucene.search.CheckedIntConsumer`.
 */
public fun interface CheckedIntConsumer<T : Throwable> {
    /** Consumes integer value [value]. */
    public fun accept(value: Int)
}

/**
 * Bulk-iteration stream over a batch of matching document IDs, matching Apache Lucene's
 * `org.apache.lucene.search.DocIdStream`.
 */
public abstract class DocIdStream {
    /** Invokes [consumer] for every remaining doc ID in this stream. */
    public open fun forEach(consumer: CheckedIntConsumer<Throwable>) {
        forEach(DocIdSetIterator.NO_MORE_DOCS, consumer)
    }

    /** Invokes [consumer] for remaining doc IDs strictly less than [upTo]. */
    public abstract fun forEach(upTo: Int, consumer: CheckedIntConsumer<Throwable>)

    /** Returns the total number of remaining doc IDs in this stream. */
    public open fun count(): Int = count(DocIdSetIterator.NO_MORE_DOCS)

    /** Returns the number of remaining doc IDs strictly less than [upTo]. */
    public abstract fun count(upTo: Int): Int

    /** Copies remaining doc IDs into [array], returning how many were written. */
    public open fun intoArray(array: IntArray): Int = intoArray(DocIdSetIterator.NO_MORE_DOCS, array)

    /** Copies up to `array.size` remaining doc IDs `< upTo` into [array]. */
    public abstract fun intoArray(upTo: Int, array: IntArray): Int

    /** Returns `true` if calling [forEach]/[count]/[intoArray] may still yield documents. */
    public abstract fun mayHaveRemaining(): Boolean
}

/**
 * Bulk document-ID collector iterator over ranges `[min, max)`, matching Apache Lucene's
 * `org.apache.lucene.search.DocIdSetBulkIterator`.
 */
public abstract class DocIdSetBulkIterator {
    /** Iterates live docs in `[min, max)` passing them into [collector]. */
    public abstract fun iterate(
        collector: LeafCollector,
        acceptDocs: Bits?,
        min: Int,
        max: Int,
    )
}

/**
 * Reusable buffer holding parallel arrays of doc IDs and float features/scores, matching Apache
 * Lucene's `org.apache.lucene.search.DocAndFloatFeatureBuffer`.
 */
public class DocAndFloatFeatureBuffer {
    /** Buffered document IDs (`0 until size`). */
    public var docs: IntArray = IntArray(0)

    /** Parallel float feature/score values (`0 until size`). */
    public var features: FloatArray = FloatArray(0)

    /** Number of populated entries. */
    public var size: Int = 0

    /** Ensures backing arrays can hold at least [capacity] entries without preserving contents. */
    public fun growNoCopy(capacity: Int) {
        if (docs.size < capacity) {
            docs = IntArray(capacity)
            features = FloatArray(capacity)
        }
    }

    /** Filters buffered entries in place, keeping only docs permitted by [liveDocs]. */
    public fun apply(liveDocs: Bits?) {
        if (liveDocs == null) return
        var newSize = 0
        for (i in 0 until size) {
            val doc = docs[i]
            if (liveDocs.get(doc)) {
                docs[newSize] = doc
                features[newSize] = features[i]
                newSize++
            }
        }
        size = newSize
    }
}

/**
 * Reusable buffer accumulating double scores across clause evaluations, matching Apache Lucene's
 * `org.apache.lucene.search.DocAndScoreAccBuffer`.
 */
public class DocAndScoreAccBuffer {
    /** Buffered document IDs (`0 until size`). */
    public var docs: IntArray = IntArray(0)

    /** Parallel accumulated double scores (`0 until size`). */
    public var scores: DoubleArray = DoubleArray(0)

    /** Number of populated entries. */
    public var size: Int = 0

    /** Ensures backing arrays can hold at least [capacity] entries without preserving contents. */
    public fun growNoCopy(capacity: Int) {
        if (docs.size < capacity) {
            docs = IntArray(capacity)
            scores = DoubleArray(capacity)
        }
    }

    /** Ensures backing arrays can hold at least [capacity] entries while preserving `0 until size`. */
    public fun grow(capacity: Int) {
        if (docs.size < capacity) {
            docs = docs.copyOf(capacity)
            scores = scores.copyOf(capacity)
        }
    }

    /** Copies `(docs, features)` from [buffer] into `(docs, scores)`. */
    public fun copyFrom(buffer: DocAndFloatFeatureBuffer) {
        growNoCopy(buffer.size)
        for (i in 0 until buffer.size) {
            docs[i] = buffer.docs[i]
            scores[i] = buffer.features[i].toDouble()
        }
        size = buffer.size
    }
}

/**
 * Encapsulates segment live/accepted documents as both random-access [Bits] and sequential
 * [DocIdSetIterator], matching Apache Lucene's `org.apache.lucene.search.AcceptDocs`.
 */
public abstract class AcceptDocs {
    /** Returns random-access accepted-doc bitset, or `null` when all docs in `[0, maxDoc)` match. */
    public abstract fun bits(): Bits?

    /** Returns an iterator over accepted doc IDs. */
    public abstract fun iterator(): DocIdSetIterator

    /** Returns estimated number of accepted documents. */
    public abstract fun cost(): Int

    public companion object {
        /** Builds [AcceptDocs] from [liveDocs] over a segment of size [maxDoc]. */
        public fun fromLiveDocs(liveDocs: Bits?, maxDoc: Int): AcceptDocs = object : AcceptDocs() {
            override fun bits(): Bits? = liveDocs

            override fun iterator(): DocIdSetIterator {
                if (liveDocs == null) {
                    return object : DocIdSetIterator() {
                        private var doc = -1
                        override fun docID() = doc
                        override fun nextDoc(): Int {
                            doc = if (doc + 1 < maxDoc) doc + 1 else NO_MORE_DOCS
                            return doc
                        }
                        override fun advance(target: Int): Int {
                            doc = if (target < maxDoc) target else NO_MORE_DOCS
                            return doc
                        }
                        override fun cost() = maxDoc.toLong()
                    }
                }
                return object : DocIdSetIterator() {
                    private var doc = -1
                    override fun docID() = doc
                    override fun nextDoc(): Int {
                        var d = doc + 1
                        while (d < maxDoc && !liveDocs.get(d)) d++
                        doc = if (d < maxDoc) d else NO_MORE_DOCS
                        return doc
                    }
                    override fun advance(target: Int): Int {
                        doc = target - 1
                        return nextDoc()
                    }
                    override fun cost() = maxDoc.toLong()
                }
            }

            override fun cost(): Int = maxDoc
        }

        /** Builds [AcceptDocs] backed by an [IOSupplier] iterator, optional [bits], and [cost]. */
        public fun fromIteratorSupplier(
            iteratorSupplier: IOSupplier<DocIdSetIterator>,
            bits: Bits?,
            cost: Int,
        ): AcceptDocs = object : AcceptDocs() {
            override fun bits(): Bits? = bits
            override fun iterator(): DocIdSetIterator = iteratorSupplier.get()
            override fun cost(): Int = cost
        }
    }
}

/**
 * Bulk range scorer driving a [LeafCollector] over `[min, max)`, matching Apache Lucene's
 * `org.apache.lucene.search.BulkScorer`.
 */
public abstract class BulkScorer {
    /**
     * Collects documents in `[min, max)` passing [acceptDocs] into [collector], returning an upper
     * bound on the next uncollected document ID (`>= max`, or [DocIdSetIterator.NO_MORE_DOCS]).
     */
    public abstract fun score(
        collector: LeafCollector,
        acceptDocs: Bits?,
        min: Int,
        max: Int,
    ): Int

    /** Returns estimated number of documents scored. */
    public abstract fun cost(): Long
}

/**
 * Lazy supplier producing a [Scorer] or [BulkScorer] once a segment lead cost is known, matching
 * Apache Lucene's `org.apache.lucene.search.ScorerSupplier`.
 */
public abstract class ScorerSupplier {
    /** Instantiates a [Scorer] tuned for [leadCost]. */
    public abstract fun get(leadCost: Long): Scorer

    /** Instantiates a [BulkScorer] (defaults to iterating [get] over [Long.MAX_VALUE]). */
    public open fun bulkScorer(): BulkScorer = DefaultBulkScorer(get(Long.MAX_VALUE))

    /** Returns estimated matching doc count. */
    public abstract fun cost(): Long

    /** Signals that this clause drives top-level scoring. */
    public open fun setTopLevelScoringClause() {}
}

internal class DefaultBulkScorer(private val scorer: Scorer) : BulkScorer() {
    override fun score(
        collector: LeafCollector,
        acceptDocs: Bits?,
        min: Int,
        max: Int,
    ): Int {
        collector.setScorer(scorer)
        val it = scorer.iterator()
        val twoPhase = scorer.twoPhaseIterator()
        var doc = if (scorer.docID() < min) it.advance(min) else scorer.docID()
        while (doc < max && doc != DocIdSetIterator.NO_MORE_DOCS) {
            if ((acceptDocs == null || acceptDocs.get(doc)) && (twoPhase == null || twoPhase.matches())) {
                collector.collect(doc)
            }
            doc = it.nextDoc()
        }
        return doc
    }

    override fun cost(): Long = scorer.iterator().cost()
}

/**
 * Indicates whether a query/weight evaluation result can be safely cached for a segment, matching
 * Apache Lucene's `org.apache.lucene.search.SegmentCacheable`.
 */
public interface SegmentCacheable {
    /** Returns `true` if results on [ctx] depend only on immutable segment state. */
    public fun isCacheable(ctx: LeafReaderContext): Boolean
}

/**
 * Strategy creating cached wrappers around [Weight] instances, matching Apache Lucene's
 * `org.apache.lucene.search.QueryCache`.
 */
public fun interface QueryCache {
    /** Wraps [weight] with caching governed by [policy]. */
    public fun doCache(weight: Weight, policy: QueryCachingPolicy): Weight
}

/**
 * Compiled per-searcher query representation producing per-segment scorers and explanations,
 * matching Apache Lucene's `org.apache.lucene.search.Weight`.
 */
public abstract class Weight protected constructor(
    private val query: Query,
) : SegmentCacheable {
    /** Returns matching term positions/offsets in [context] for [doc], or `null` if none. */
    public open fun matches(context: LeafReaderContext, doc: Int): Matches? = null

    /** Explains how [doc] in [context] matched and scored. */
    public abstract fun explain(context: LeafReaderContext, doc: Int): Explanation

    /** Returns the [Query] this weight evaluates. */
    public fun getQuery(): Query = query

    /** Opens a [Scorer] over [context], or `null` when no documents can match. */
    public fun scorer(context: LeafReaderContext): Scorer? =
        scorerSupplier(context)?.get(Long.MAX_VALUE)

    /** Returns a [ScorerSupplier] for [context], or `null` when no documents can match. */
    public abstract fun scorerSupplier(context: LeafReaderContext): ScorerSupplier?

    /** Opens a [BulkScorer] for [context], or `null` when no documents can match. */
    public fun bulkScorer(context: LeafReaderContext): BulkScorer? =
        scorerSupplier(context)?.bulkScorer()

    /** Returns an exact match count in [context], or `-1` if unknown in O(1). */
    public open fun count(context: LeafReaderContext): Int = -1
}

/**
 * Base [Weight] emitting constant score [score] for all matching documents, matching Apache Lucene's
 * `org.apache.lucene.search.ConstantScoreWeight`.
 */
public abstract class ConstantScoreWeight protected constructor(
    query: Query,
    private val score: Float,
) : Weight(query) {
    /** Returns this weight's constant score. */
    protected fun score(): Float = score

    override fun explain(context: LeafReaderContext, doc: Int): Explanation {
        val s = scorer(context) ?: return Explanation.noMatch("${getQuery()} doesn't match id $doc")
        val twoPhase = s.twoPhaseIterator()
        val matched = if (twoPhase != null) {
            twoPhase.approximation().advance(doc) == doc && twoPhase.matches()
        } else {
            s.iterator().advance(doc) == doc
        }
        return if (matched) {
            Explanation.match(score.toDouble(), "${getQuery()}")
        } else {
            Explanation.noMatch("${getQuery()} doesn't match id $doc")
        }
    }
}

/**
 * [Scorer] returning a fixed constant score for every matching document, matching Apache Lucene's
 * `org.apache.lucene.search.ConstantScoreScorer`.
 */
public class ConstantScoreScorer : Scorer {
    private val constScore: Float
    private val scoreMode: ScoreMode
    private val disi: DocIdSetIterator
    private val twoPhaseIterator: TwoPhaseIterator?
    private val approximation: DocIdSetIterator

    /** Creates a constant-score scorer over [disi]. */
    public constructor(score: Float, scoreMode: ScoreMode, disi: DocIdSetIterator) {
        this.constScore = score
        this.scoreMode = scoreMode
        this.twoPhaseIterator = null
        this.approximation = disi
        this.disi = disi
    }

    /** Creates a constant-score scorer confirmed by [twoPhaseIterator]. */
    public constructor(score: Float, scoreMode: ScoreMode, twoPhaseIterator: TwoPhaseIterator) {
        this.constScore = score
        this.scoreMode = scoreMode
        this.twoPhaseIterator = twoPhaseIterator
        this.approximation = twoPhaseIterator.approximation()
        this.disi = TwoPhaseIterator.asDocIdSetIterator(twoPhaseIterator)
    }

    override fun getMaxScore(upTo: Int): Float = constScore

    override fun setMinCompetitiveScoreValue(minScore: Float) {
        if (scoreMode == ScoreMode.TOP_SCORES && minScore > constScore) {
            minCompetitiveScore = minScore
        }
    }

    override fun iterator(): DocIdSetIterator {
        val minComp = minCompetitiveScore
        return if (scoreMode == ScoreMode.TOP_SCORES && minComp > constScore) {
            emptyIterator()
        } else {
            disi
        }
    }

    override fun twoPhaseIterator(): TwoPhaseIterator? = twoPhaseIterator

    override fun docID(): Int = approximation.docID()

    override fun score(): Float = constScore

    private fun emptyIterator(): DocIdSetIterator = object : DocIdSetIterator() {
        private var doc = NO_MORE_DOCS
        override fun docID() = doc
        override fun nextDoc() = NO_MORE_DOCS.also { doc = it }
        override fun advance(target: Int) = NO_MORE_DOCS.also { doc = it }
        override fun cost() = 0L
    }
}

/**
 * [ScorerSupplier] producing [ConstantScoreScorer]s from an iterator factory, matching Apache
 * Lucene's `org.apache.lucene.search.ConstantScoreScorerSupplier`.
 */
public abstract class ConstantScoreScorerSupplier protected constructor(
    private val score: Float,
    private val scoreMode: ScoreMode,
    private val maxDoc: Int,
) : ScorerSupplier() {
    /** Opens the matching [DocIdSetIterator] for [leadCost]. */
    public abstract fun iterator(leadCost: Long): DocIdSetIterator

    final override fun get(leadCost: Long): Scorer =
        ConstantScoreScorer(score, scoreMode, iterator(leadCost))

    final override fun bulkScorer(): BulkScorer = DefaultBulkScorer(get(maxDoc.toLong()))

    public companion object {
        /** Returns a supplier matching all documents `0 until maxDoc`. */
        public fun matchAll(
            score: Float,
            scoreMode: ScoreMode,
            maxDoc: Int,
        ): ConstantScoreScorerSupplier = object : ConstantScoreScorerSupplier(score, scoreMode, maxDoc) {
            override fun iterator(leadCost: Long): DocIdSetIterator = object : DocIdSetIterator() {
                private var doc = -1
                override fun docID() = doc
                override fun nextDoc(): Int {
                    doc = if (doc + 1 < maxDoc) doc + 1 else NO_MORE_DOCS
                    return doc
                }
                override fun advance(target: Int): Int {
                    doc = if (target < maxDoc) target else NO_MORE_DOCS
                    return doc
                }
                override fun cost() = maxDoc.toLong()
            }

            override fun cost(): Long = maxDoc.toLong()
        }

        /** Returns a supplier wrapping prebuilt [iterator]. */
        public fun fromIterator(
            iterator: DocIdSetIterator,
            score: Float,
            scoreMode: ScoreMode,
            maxDoc: Int,
        ): ConstantScoreScorerSupplier = object : ConstantScoreScorerSupplier(score, scoreMode, maxDoc) {
            override fun iterator(leadCost: Long): DocIdSetIterator = iterator
            override fun cost(): Long = iterator.cost()
        }
    }
}

/**
 * Forwarding wrapper around another [Scorer], matching Apache Lucene's
 * `org.apache.lucene.search.FilterScorer`.
 */
public abstract class FilterScorer(
    /** Wrapped delegate scorer. */
    protected val delegate: Scorer,
) : Scorer(), Unwrappable<Scorer> {
    override fun score(): Float = delegate.score()

    final override fun docID(): Int = delegate.docID()

    final override fun iterator(): DocIdSetIterator = delegate.iterator()

    final override fun twoPhaseIterator(): TwoPhaseIterator? = delegate.twoPhaseIterator()

    override fun unwrap(): Scorer = delegate
}

/**
 * Forwarding wrapper around another [Weight], matching Apache Lucene's
 * `org.apache.lucene.search.FilterWeight`.
 */
public abstract class FilterWeight protected constructor(
    /** Wrapped delegate weight. */
    protected val delegate: Weight,
) : Weight(delegate.getQuery()) {
    override fun isCacheable(ctx: LeafReaderContext): Boolean = delegate.isCacheable(ctx)

    override fun explain(context: LeafReaderContext, doc: Int): Explanation =
        delegate.explain(context, doc)

    override fun matches(context: LeafReaderContext, doc: Int): Matches? =
        delegate.matches(context, doc)

    override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier? =
        delegate.scorerSupplier(context)

    override fun count(context: LeafReaderContext): Int = delegate.count(context)
}

/**
 * Caches block maximum scores computed from an [ImpactsSource] and [SimScorer], matching Apache
 * Lucene's `org.apache.lucene.search.MaxScoreCache`.
 */
public class MaxScoreCache(
    private val impactsSource: ImpactsSource,
    private val scorer: SimScorer,
) {
    private var levelCount: Int = 0
    private var maxScoreCache: FloatArray = FloatArray(0)
    private var maxScoreUpTo: IntArray = IntArray(0)
    private var cachedAdvanceUpTo: Int = -1

    /** Shallow-advances to the block covering [target] and returns its inclusive upper doc bound. */
    public fun advanceShallow(target: Int): Int {
        cachedAdvanceUpTo = impactsSource.advanceShallow(target)
        return cachedAdvanceUpTo
    }

    /** Returns an upper bound on scores for all documents up to [upTo]. */
    public fun getMaxScore(upTo: Int): Float {
        if (cachedAdvanceUpTo < upTo) {
            cachedAdvanceUpTo = impactsSource.advanceShallow(upTo)
        }
        val impacts = impactsSource.getImpacts()
        val numLevels = impacts.numLevels()
        if (maxScoreCache.size < numLevels) {
            maxScoreCache = FloatArray(numLevels) { Float.NEGATIVE_INFINITY }
            maxScoreUpTo = IntArray(numLevels) { -1 }
        }
        levelCount = numLevels
        for (level in 0 until numLevels) {
            val rawUpTo = impacts.getDocIdUpTo(level)
            val levelUpTo = if (rawUpTo == DocIdSetIterator.NO_MORE_DOCS && cachedAdvanceUpTo >= upTo) {
                cachedAdvanceUpTo
            } else {
                rawUpTo
            }
            if (levelUpTo >= upTo) {
                if (maxScoreUpTo[level] != levelUpTo) {
                    maxScoreCache[level] = computeMaxScore(impacts.getImpacts(level))
                    maxScoreUpTo[level] = levelUpTo
                }
                return maxScoreCache[level]
            }
        }
        return computeMaxScore(impacts.getImpacts(numLevels - 1))
    }

    private fun computeMaxScore(impacts: List<Impact>): Float {
        if (impacts.isEmpty()) return 0f
        var maxScore = 0f
        for (imp in impacts) {
            maxScore = max(maxScore, scorer.score(imp.freq.toFloat(), imp.norm))
        }
        return maxScore
    }
}

/**
 * [DocIdSetIterator] wrapper skipping blocks whose maximum possible score via [maxScoreCache] falls
 * below the collector's competitive threshold, matching Apache Lucene's
 * `org.apache.lucene.search.ImpactsDISI`.
 */
public class ImpactsDISI(
    delegate: DocIdSetIterator,
    private val maxScoreCache: MaxScoreCache,
) : FilterDocIdSetIterator(delegate) {
    private var minCompetitiveScore: Float = 0f
    private var globalMaxScore: Float = Float.POSITIVE_INFINITY
    private var blockMaxScore: Float = Float.POSITIVE_INFINITY
    private var blockUpTo: Int = -1

    /** Returns the [MaxScoreCache] backing block score pruning. */
    public fun getMaxScoreCache(): MaxScoreCache = maxScoreCache

    /** Sets the minimum score required for documents to remain competitive. */
    public fun setMinCompetitiveScore(minCompetitiveScore: Float) {
        this.minCompetitiveScore = minCompetitiveScore
    }

    private fun advancePastNonCompetitiveBlocks(startTarget: Int): Int {
        var doc = `in`.advance(startTarget)
        while (doc != NO_MORE_DOCS) {
            if (doc > blockUpTo) {
                blockUpTo = maxScoreCache.advanceShallow(doc)
                blockMaxScore = maxScoreCache.getMaxScore(blockUpTo)
            }
            if (blockMaxScore >= minCompetitiveScore || globalMaxScore < minCompetitiveScore) {
                return doc
            }
            if (blockUpTo == NO_MORE_DOCS) {
                return NO_MORE_DOCS
            }
            doc = `in`.advance(blockUpTo + 1)
        }
        return NO_MORE_DOCS
    }

    override fun advance(target: Int): Int =
        if (minCompetitiveScore <= 0f) {
            `in`.advance(target)
        } else {
            advancePastNonCompetitiveBlocks(target)
        }

    override fun nextDoc(): Int =
        if (minCompetitiveScore <= 0f) {
            `in`.nextDoc()
        } else {
            advancePastNonCompetitiveBlocks(`in`.docID() + 1)
        }
}

/**
 * Scores matching postings from a single term via [SimScorer] and optional length [norms],
 * matching Apache Lucene's `org.apache.lucene.search.TermScorer`.
 */
public class TermScorer : Scorer {
    private val postings: PostingsEnum
    private val docIdIterator: DocIdSetIterator
    private val simScorer: SimScorer
    private val norms: NumericDocValues?
    private val maxScoreCache: MaxScoreCache?

    /** Creates a [TermScorer] over [postings] with [simScorer] and optional [norms]. */
    public constructor(
        postings: PostingsEnum,
        simScorer: SimScorer,
        norms: NumericDocValues?,
    ) {
        this.postings = postings
        this.simScorer = simScorer
        this.norms = norms
        this.maxScoreCache = null
        this.docIdIterator = postings
    }

    /** Creates an impact-pruning [TermScorer] when [impacts] exposes block impacts. */
    public constructor(
        impacts: com.oddlyclever.kucene.store.index.ImpactsEnum,
        simScorer: SimScorer,
        norms: NumericDocValues?,
        topScores: Boolean,
    ) {
        this.postings = impacts
        this.simScorer = simScorer
        this.norms = norms
        if (topScores) {
            val cache = MaxScoreCache(impacts, simScorer)
            this.maxScoreCache = cache
            this.docIdIterator = ImpactsDISI(impacts, cache)
        } else {
            this.maxScoreCache = null
            this.docIdIterator = impacts
        }
    }

    override fun docID(): Int = postings.docID()

    /** Returns the term frequency of the current document. */
    public fun freq(): Int = postings.freq()

    override fun iterator(): DocIdSetIterator = docIdIterator

    override fun score(): Float {
        val doc = postings.docID()
        val norm = if (norms != null && norms.advanceExact(doc)) norms.longValue() else 1L
        return simScorer.score(postings.freq().toFloat(), norm)
    }

    override fun smoothingScore(docId: Int): Float = simScorer.score(0f, 1L)

    override fun advanceShallow(target: Int): Int =
        maxScoreCache?.advanceShallow(target) ?: DocIdSetIterator.NO_MORE_DOCS

    override fun getMaxScore(upTo: Int): Float =
        maxScoreCache?.getMaxScore(upTo) ?: Float.POSITIVE_INFINITY

    override fun setMinCompetitiveScoreValue(minScore: Float) {
        super.setMinCompetitiveScoreValue(minScore)
        val disi = docIdIterator
        if (disi is ImpactsDISI) {
            disi.setMinCompetitiveScore(minScore)
        }
    }
}

/**
 * Base class for Indri inference-network belief scorers, matching Apache Lucene's
 * `org.apache.lucene.search.IndriScorer`.
 */
public abstract class IndriScorer protected constructor(
    /** Clause weight/boost factor in Indri belief combination. */
    private val boost: Float = 1.0f,
) : Scorer() {
    /** Returns the smoothing fallback score evaluated when a clause misses [docId]. */
    abstract override fun smoothingScore(docId: Int): Float

    /** Returns the boost multiplier attached to this scorer. */
    public fun getBoost(): Float = boost
}

/**
 * Disjunction-style combiner base for Indri query operators, matching Apache Lucene's
 * `org.apache.lucene.search.IndriDisjunctionScorer`.
 */
public abstract class IndriDisjunctionScorer protected constructor(
    /** Child clause scorers combined at each document. */
    protected val subScorers: List<Scorer>,
    /** Whether sub-clauses compute scores or act as boolean filters. */
    protected val scoreMode: ScoreMode,
    boost: Float = 1.0f,
) : IndriScorer(boost) {
    private val minDocIterator: DocIdSetIterator = object : DocIdSetIterator() {
        private var currentDoc = -1

        override fun docID(): Int = currentDoc

        override fun nextDoc(): Int = advance(currentDoc + 1)

        override fun advance(target: Int): Int {
            var minDoc = NO_MORE_DOCS
            for (s in subScorers) {
                val it = s.iterator()
                var d = it.docID()
                if (d < target) d = it.advance(target)
                if (d < minDoc) minDoc = d
            }
            currentDoc = minDoc
            return currentDoc
        }

        override fun cost(): Long = subScorers.sumOf { it.iterator().cost() }
    }

    override fun iterator(): DocIdSetIterator = minDocIterator

    override fun getMaxScore(upTo: Int): Float =
        subScorers.sumOf { it.getMaxScore(upTo).toDouble() }.toFloat()

    /** Returns sub-scorers positioned at the current document. */
    public fun getSubMatches(): List<Scorer> {
        val doc = docID()
        return subScorers.filter { it.docID() == doc }
    }

    /** Computes combined score across all clauses given matched [subMatches]. */
    public abstract fun score(subMatches: List<Scorer>): Float

    /** Computes combined smoothing score when evaluating missing clauses at [docId]. */
    public abstract fun smoothingScore(subMatches: List<Scorer>, docId: Int): Float

    override fun score(): Float = score(getSubMatches())

    override fun smoothingScore(docId: Int): Float = smoothingScore(getSubMatches(), docId)

    override fun docID(): Int = minDocIterator.docID()
}

/**
 * Indri probabilistic `#band` / `#and` geometric-mean belief scorer, matching Apache Lucene's
 * `org.apache.lucene.search.IndriAndScorer`.
 */
public open class IndriAndScorer(
    subScorers: List<Scorer>,
    scoreMode: ScoreMode,
    boost: Float = 1.0f,
) : IndriDisjunctionScorer(subScorers, scoreMode, boost) {
    private val boostSum: Float = run {
        var total = 0f
        for (s in subScorers) {
            total += if (s is IndriScorer) s.getBoost() else 1f
        }
        total
    }

    override fun score(subMatches: List<Scorer>): Float {
        if (subScorers.isEmpty()) return 0f
        val doc = docID()
        var totalLogScore = 0.0
        for (s in subScorers) {
            val w = if (s is IndriScorer) s.getBoost() else 1f
            val clauseScore = if (s.docID() == doc) s.score() else s.smoothingScore(doc)
            totalLogScore += w * clauseScore.toDouble()
        }
        return if (boostSum == 0f) 0f else (totalLogScore / boostSum).toFloat()
    }

    override fun smoothingScore(subMatches: List<Scorer>, docId: Int): Float {
        if (subScorers.isEmpty()) return 0f
        var totalLogScore = 0.0
        for (s in subScorers) {
            val w = if (s is IndriScorer) s.getBoost() else 1f
            totalLogScore += w * s.smoothingScore(docId).toDouble()
        }
        return if (boostSum == 0f) 0f else (totalLogScore / boostSum).toFloat()
    }
}

/**
 * Weight compiling an [IndriAndQuery] into leaf [IndriAndScorer]s, matching Apache Lucene's
 * `org.apache.lucene.search.IndriAndWeight`.
 */
public open class IndriAndWeight(
    /** Compiled query. */
    private val indriQuery: IndriAndQuery,
    searcher: IndexSearcher,
    private val scoreMode: ScoreMode,
    private val boost: Float = 1.0f,
) : Weight(indriQuery) {
    private val searcherRef: IndexSearcher = searcher

    override fun isCacheable(ctx: LeafReaderContext): Boolean = true

    override fun explain(context: LeafReaderContext, doc: Int): Explanation {
        val scores = searcherRef.matchingScores(indriQuery)
        val s = scores[doc + context.docBase]
        return if (s != null) {
            Explanation.match(s, "IndriAndWeight($indriQuery, boost=$boost)")
        } else {
            Explanation.noMatch("IndriAndWeight($indriQuery) did not match doc $doc")
        }
    }

    override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier? {
        val clauseDocs = ArrayList<IntArray>()
        for (clause in indriQuery.clauses) {
            val matches = searcherRef.matchingScores(clause.query)
            val localDocs = matches.keys
                .map { it - context.docBase }
                .filter { it in 0 until context.reader.maxDoc }
                .sorted()
                .toIntArray()
            clauseDocs.add(localDocs)
        }
        if (clauseDocs.all { it.isEmpty() }) return null
        val scorers = indriQuery.clauses.indices.map { i ->
            val it = IntArrayDocIdSetIterator(clauseDocs[i])
            ConstantScoreScorer(clauseBoost(indriQuery.clauses[i].query), scoreMode, it)
        }
        return object : ScorerSupplier() {
            override fun get(leadCost: Long): Scorer =
                IndriAndScorer(scorers, scoreMode, boost)

            override fun cost(): Long = clauseDocs.sumOf { it.size.toLong() }
        }
    }

    private fun clauseBoost(q: Query): Float = if (q is BoostQuery) q.boost else 1.0f
}

/**
 * Streaming scorer computing similarity against stored vector values, matching Apache Lucene's
 * `org.apache.lucene.search.VectorScorer`.
 */
public interface VectorScorer {
    /** Batch-scoring helper interface matching `VectorScorer.Bulk`. */
    public interface Bulk {
        /** Computes similarity scores into [buffer] for the next batch of vectors. */
        public fun nextDocsAndScores(
            upTo: Int,
            acceptDocs: Bits?,
            buffer: DocAndFloatFeatureBuffer,
        )
    }

    /** Returns the similarity score for the vector at the current document. */
    public fun score(): Float

    /** Returns the [DocIdSetIterator] over documents carrying vectors in this leaf. */
    public fun iterator(): DocIdSetIterator

    /** Returns a [Bulk] scorer iterating over documents selected by [acceptDocs]. */
    public fun bulk(acceptDocs: DocIdSetIterator): Bulk {
        val outerAcceptDocs = acceptDocs
        return object : Bulk {
            private val scorer = this@VectorScorer
            override fun nextDocsAndScores(
                upTo: Int,
                acceptDocs: Bits?,
                buffer: DocAndFloatFeatureBuffer,
            ) {
                buffer.growNoCopy(DEFAULT_BULK_BATCH_SIZE)
                var count = 0
                val it = scorer.iterator()
                var itDoc = it.docID()
                var d = outerAcceptDocs.docID()
                if (d < 0) d = outerAcceptDocs.nextDoc()
                while (d < upTo && count < DEFAULT_BULK_BATCH_SIZE) {
                    if (acceptDocs == null || acceptDocs.get(d)) {
                        if (itDoc < d) {
                            itDoc = it.advance(d)
                        }
                        if (itDoc == d) {
                            buffer.docs[count] = d
                            buffer.features[count] = scorer.score()
                            count++
                        }
                    }
                    d = outerAcceptDocs.nextDoc()
                }
                buffer.size = count
            }
        }
    }

    public companion object {
        /** Default batch size used by bulk vector scoring (`64`). */
        public const val DEFAULT_BULK_BATCH_SIZE: Int = 64
    }
}
