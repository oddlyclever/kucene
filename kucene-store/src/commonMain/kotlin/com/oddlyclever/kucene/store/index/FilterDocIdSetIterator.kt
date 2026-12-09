package com.oddlyclever.kucene.store.index

/**
 * Wrapper around a [DocIdSetIterator], matching Apache Lucene's `FilterDocIdSetIterator`.
 */
public open class FilterDocIdSetIterator(
    delegate: DocIdSetIterator,
) : DocIdSetIterator() {
    /** Wrapped delegate iterator. */
    protected val `in`: DocIdSetIterator = delegate

    /** Returns the underlying wrapped [DocIdSetIterator]. */
    public fun getDelegate(): DocIdSetIterator = `in`

    override fun docID(): Int = `in`.docID()

    override fun nextDoc(): Int = `in`.nextDoc()

    override fun advance(target: Int): Int = `in`.advance(target)

    override fun cost(): Long = `in`.cost()
}

/**
 * Abstract decorator over a [DocIdSetIterator] that filters documents on demand using [match],
 * matching Apache Lucene's `FilteredDocIdSetIterator`.
 */
public abstract class FilteredDocIdSetIterator(
    /** Wrapped underlying iterator. */
    protected val innerIter: DocIdSetIterator,
) : DocIdSetIterator() {
    /** Current document ID (`-1` initially, or [DocIdSetIterator.NO_MORE_DOCS] when exhausted). */
    protected var doc: Int = -1

    /** Returns the wrapped [DocIdSetIterator]. */
    public fun getDelegate(): DocIdSetIterator = innerIter

    /** Returns `true` if [doc] should be emitted by this iterator. */
    protected abstract fun match(doc: Int): Boolean

    override fun docID(): Int = doc

    override fun nextDoc(): Int {
        while (true) {
            doc = innerIter.nextDoc()
            if (doc == NO_MORE_DOCS || match(doc)) {
                return doc
            }
        }
    }

    override fun advance(target: Int): Int {
        doc = innerIter.advance(target)
        if (doc != NO_MORE_DOCS && !match(doc)) {
            while (true) {
                doc = innerIter.nextDoc()
                if (doc == NO_MORE_DOCS || match(doc)) {
                    return doc
                }
            }
        }
        return doc
    }

    override fun cost(): Long = innerIter.cost()
}

/**
 * Conjunction iterator factory intersecting two or more [DocIdSetIterator]s and optional
 * [TwoPhaseIterator]s in ascending order of document ID, collapsing nested conjunctions and
 * accelerating dense [BitSetIterator] masks, matching Apache Lucene's
 * `org.apache.lucene.search.ConjunctionUtils` and `ConjunctionDISI`.
 */
public object ConjunctionUtils {
    /**
     * Returns a [DocIdSetIterator] yielding only document IDs present in all supplied [iterators]
     * (requires at least 2 iterators).
     */
    public fun intersectIterators(iterators: List<DocIdSetIterator>): DocIdSetIterator {
        require(iterators.size >= 2) {
            "Cannot make a ConjunctionDISI of less than 2 iterators (got: ${iterators.size})"
        }
        val allIterators = ArrayList<DocIdSetIterator>()
        val twoPhaseIterators = ArrayList<TwoPhaseIterator>()
        for (iterator in iterators) {
            addIterator(iterator, allIterators, twoPhaseIterators)
        }
        return createConjunction(allIterators, twoPhaseIterators)
    }

    /**
     * Builds a conjunctive [DocIdSetIterator] combining [allIterators] and [twoPhaseIterators],
     * sorting by ascending cost, applying dense [BitSetIterator]s as masks, and chaining any
     * [TwoPhaseIterator]s by ascending [TwoPhaseIterator.matchCost].
     *
     * @throws IllegalArgumentException if sub-iterators are not currently positioned on the same
     *   document ID.
     */
    public fun createConjunction(
        allIterators: List<DocIdSetIterator>,
        twoPhaseIterators: List<TwoPhaseIterator>,
    ): DocIdSetIterator {
        require(allIterators.isNotEmpty() || twoPhaseIterators.isNotEmpty()) {
            "Conjunction requires at least one iterator"
        }
        val curDoc = if (allIterators.isNotEmpty()) {
            allIterators[0].docID()
        } else {
            twoPhaseIterators[0].approximation().docID()
        }
        var minCost = Long.MAX_VALUE
        for (it in allIterators) {
            if (it.docID() != curDoc) {
                throwSubIteratorsNotOnSameDocument()
            }
            minCost = minOf(it.cost(), minCost)
        }
        for (tpi in twoPhaseIterators) {
            if (tpi.approximation().docID() != curDoc) {
                throwSubIteratorsNotOnSameDocument()
            }
        }

        val bitSetIterators = ArrayList<BitSetIterator>()
        val iterators = ArrayList<DocIdSetIterator>()
        for (iterator in allIterators) {
            if (iterator is BitSetIterator && iterator.cost() > minCost) {
                bitSetIterators.add(iterator)
            } else {
                iterators.add(iterator)
            }
        }

        var disi: DocIdSetIterator = if (iterators.size == 1) {
            iterators[0]
        } else {
            iterators.sortWith { o1, o2 -> o1.cost().compareTo(o2.cost()) }
            ConjunctionDISI(iterators)
        }

        if (bitSetIterators.isNotEmpty()) {
            disi = BitSetConjunctionDISI(disi, bitSetIterators)
        }

        if (twoPhaseIterators.isNotEmpty()) {
            disi = TwoPhaseIterator.asDocIdSetIterator(
                ConjunctionTwoPhaseIterator(disi, twoPhaseIterators),
            )
        }

        return disi
    }

    /**
     * Unwraps and adds [disi] into [allIterators] / [twoPhaseIterators], flattening any nested
     * conjunctions or [TwoPhaseIterator] views.
     */
    public fun addIterator(
        disi: DocIdSetIterator,
        allIterators: MutableList<DocIdSetIterator>,
        twoPhaseIterators: MutableList<TwoPhaseIterator>,
    ) {
        val twoPhase = TwoPhaseIterator.unwrap(disi)
        if (twoPhase != null) {
            addTwoPhaseIterator(twoPhase, allIterators, twoPhaseIterators)
        } else if (disi is ConjunctionDISI) {
            allIterators.add(disi.lead1)
            allIterators.add(disi.lead2)
            for (other in disi.others) {
                allIterators.add(other)
            }
        } else if (disi is BitSetConjunctionDISI) {
            allIterators.add(disi.lead)
            for (bsi in disi.bitSetIterators) {
                allIterators.add(bsi)
            }
        } else {
            allIterators.add(disi)
        }
    }

    /**
     * Decomposes [twoPhaseIter] into its approximation and confirmation phases and appends them to
     * [allIterators] / [twoPhaseIterators], flattening nested conjunctions.
     */
    public fun addTwoPhaseIterator(
        twoPhaseIter: TwoPhaseIterator,
        allIterators: MutableList<DocIdSetIterator>,
        twoPhaseIterators: MutableList<TwoPhaseIterator>,
    ) {
        addIterator(twoPhaseIter.approximation(), allIterators, twoPhaseIterators)
        if (twoPhaseIter is ConjunctionTwoPhaseIterator) {
            for (sub in twoPhaseIter.twoPhaseIterators) {
                twoPhaseIterators.add(sub)
            }
        } else {
            twoPhaseIterators.add(twoPhaseIter)
        }
    }

    private fun throwSubIteratorsNotOnSameDocument(): Nothing =
        throw IllegalArgumentException("Sub-iterators of ConjunctionDISI are not on the same document!")

    private class ConjunctionDISI(
        iterators: List<DocIdSetIterator>,
    ) : FilterDocIdSetIterator(iterators[0]) {
        val lead1: DocIdSetIterator = iterators[0]
        val lead2: DocIdSetIterator = iterators[1]
        val others: Array<DocIdSetIterator> = Array(iterators.size - 2) { idx -> iterators[idx + 2] }

        override fun advance(target: Int): Int {
            check(itersOnSameDoc()) { "Sub-iterators of ConjunctionDISI are not on the same document!" }
            return doNext(lead1.advance(target))
        }

        override fun nextDoc(): Int {
            check(itersOnSameDoc()) { "Sub-iterators of ConjunctionDISI are not on the same document!" }
            return doNext(lead1.nextDoc())
        }

        private fun doNext(initialDoc: Int): Int {
            var doc = initialDoc
            advanceHead@ while (true) {
                val next2 = lead2.advance(doc)
                if (next2 != doc) {
                    doc = lead1.advance(next2)
                    if (next2 != doc) {
                        continue
                    }
                }
                for (other in others) {
                    if (other.docID() < doc) {
                        val next = other.advance(doc)
                        if (next > doc) {
                            doc = lead1.advance(next)
                            continue@advanceHead
                        }
                    }
                }
                return doc
            }
        }

        private fun itersOnSameDoc(): Boolean {
            val curDoc = lead1.docID()
            if (lead2.docID() != curDoc) return false
            for (other in others) {
                if (other.docID() != curDoc) return false
            }
            return true
        }
    }

    private class BitSetConjunctionDISI(
        val lead: DocIdSetIterator,
        bitSetList: List<BitSetIterator>,
    ) : FilterDocIdSetIterator(lead) {
        val bitSetIterators: Array<BitSetIterator>
        val bitSets: Array<BitSet>
        private val minLength: Int
        private var scratch: FixedBitSet? = null

        init {
            bitSetIterators = bitSetList.toTypedArray()
            bitSetIterators.sortWith { a, b -> a.cost().compareTo(b.cost()) }
            bitSets = Array(bitSetIterators.size) { idx -> bitSetIterators[idx].bitSet }
            var minLen = Int.MAX_VALUE
            for (bs in bitSets) {
                minLen = minOf(minLen, bs.length)
            }
            minLength = minLen
        }

        override fun nextDoc(): Int {
            check(itersOnSameDoc()) { "Sub-iterators of ConjunctionDISI are not on the same document!" }
            return doNext(lead.nextDoc())
        }

        override fun advance(target: Int): Int {
            check(itersOnSameDoc()) { "Sub-iterators of ConjunctionDISI are not on the same document!" }
            return doNext(lead.advance(target))
        }

        override fun intoBitSet(upTo: Int, bitSet: FixedBitSet, offset: Int) {
            var doc = docID()
            if (doc >= upTo) return
            if (lead.cost() < bitSet.length) {
                super.intoBitSet(upTo, bitSet, offset)
                return
            }

            var bulkUpTo = minOf(upTo, minLength)
            val destinationEnd = offset.toLong() + bitSet.length.toLong()
            if (destinationEnd < bulkUpTo) {
                bulkUpTo = destinationEnd.toInt()
            }

            if (doc < bulkUpTo) {
                val win = scratch?.takeIf { it.length == bitSet.length }?.also { it.clear() }
                    ?: FixedBitSet(bitSet.length).also { scratch = it }
                lead.intoBitSet(bulkUpTo, win, offset)
                for (mask in bitSets) {
                    mask.applyMask(win, offset)
                }
                bitSet.or(win)
                doNext(lead.docID())
            }

            if (docID() < upTo) {
                super.intoBitSet(upTo, bitSet, offset)
            }
        }

        private fun doNext(initialDoc: Int): Int {
            var doc = initialDoc
            advanceLead@ while (true) {
                if (doc >= minLength) {
                    if (doc != NO_MORE_DOCS) {
                        lead.advance(NO_MORE_DOCS)
                    }
                    for (it in bitSetIterators) {
                        it.setDocId(NO_MORE_DOCS)
                    }
                    return NO_MORE_DOCS
                }
                for (bs in bitSets) {
                    if (!bs.get(doc)) {
                        doc = lead.nextDoc()
                        continue@advanceLead
                    }
                }
                for (it in bitSetIterators) {
                    it.setDocId(doc)
                }
                return doc
            }
        }

        private fun itersOnSameDoc(): Boolean {
            val curDoc = lead.docID()
            for (it in bitSetIterators) {
                if (it.docID() != curDoc) return false
            }
            return true
        }
    }

    private class ConjunctionTwoPhaseIterator(
        approximation: DocIdSetIterator,
        subIterators: List<TwoPhaseIterator>,
    ) : TwoPhaseIterator(approximation) {
        val twoPhaseIterators: Array<TwoPhaseIterator>
        private val matchCostValue: Float

        init {
            val sorted = subIterators.sortedWith { o1, o2 -> o1.matchCost().compareTo(o2.matchCost()) }
            twoPhaseIterators = sorted.toTypedArray()
            var total = 0f
            for (tpi in twoPhaseIterators) {
                total += tpi.matchCost()
            }
            matchCostValue = total
        }

        override fun matches(): Boolean {
            for (tpi in twoPhaseIterators) {
                if (!tpi.matches()) return false
            }
            return true
        }

        override fun matchCost(): Float = matchCostValue
    }
}
