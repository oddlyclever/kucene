package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.LeafReaderContext

/**
 * A [Scorer] over precomputed, ascending segment-local [docs] and their [scores]. Scores are held as doubles so
 * that Kotlin/JS, where `Float` arithmetic stays in double precision, reports them exactly as they were computed
 * rather than rounded by a 32-bit `FloatArray`.
 */
internal class ArrayScorer(
    private val docs: IntArray,
    private val scores: DoubleArray,
) : Scorer() {
    private var index = -1

    private val iterator = object : DocIdSetIterator() {
        override fun docID(): Int = when {
            index < 0 -> -1
            index >= docs.size -> NO_MORE_DOCS
            else -> docs[index]
        }

        override fun nextDoc(): Int {
            if (index < docs.size) index++
            return docID()
        }

        override fun advance(target: Int): Int {
            while (docID() < target) nextDoc()
            return docID()
        }

        override fun cost(): Long = docs.size.toLong()
    }

    override fun docID(): Int = iterator.docID()

    override fun iterator(): DocIdSetIterator = iterator

    override fun score(): Float = scores[index].toFloat()

    override fun getMaxScore(upTo: Int): Float = (scores.maxOrNull() ?: 0.0).toFloat()
}

