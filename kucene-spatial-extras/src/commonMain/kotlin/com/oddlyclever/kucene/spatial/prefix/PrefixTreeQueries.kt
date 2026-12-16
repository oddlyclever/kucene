package com.oddlyclever.kucene.spatial.prefix

import com.oddlyclever.kucene.ConstantScoreScorer
import com.oddlyclever.kucene.ConstantScoreWeight
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.QueryVisitor
import com.oddlyclever.kucene.ScoreMode
import com.oddlyclever.kucene.Scorer
import com.oddlyclever.kucene.ScorerSupplier
import com.oddlyclever.kucene.Weight
import com.oddlyclever.kucene.spatial.prefix.tree.Cell
import com.oddlyclever.kucene.spatial.prefix.tree.CellIterator
import com.oddlyclever.kucene.spatial.prefix.tree.SpatialPrefixTree
import com.oddlyclever.kucene.spatial.shape.Circle
import com.oddlyclever.kucene.spatial.shape.Point
import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.shape.SpatialRelation
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.math.max
import kotlin.math.min

/** Compact fixed-size bitset supporting union, subtraction, and [DocIdSetIterator] iteration. */
public class SpatialBitSet(public val numBits: Int) : Bits {
    private val words = LongArray((numBits + 63) ushr 6)

    override val length: Int get() = numBits

    override fun get(index: Int): Boolean {
        val wordIdx = index ushr 6
        if (wordIdx !in words.indices) return false
        return (words[wordIdx] and (1L shl (index and 63))) != 0L
    }

    /** Marks document [index] as set. */
    public fun set(index: Int) {
        if (index !in 0 until numBits) return
        val wordIdx = index ushr 6
        words[wordIdx] = words[wordIdx] or (1L shl (index and 63))
    }

    /** Clears bits present in [other] (`this = this AND NOT other`). */
    public fun andNot(other: SpatialBitSet) {
        val n = min(words.size, other.words.size)
        for (i in 0 until n) {
            words[i] = words[i] and other.words[i].inv()
        }
    }

    /** Adds all bits from [other] (`this = this OR other`). */
    public fun or(other: SpatialBitSet) {
        val n = min(words.size, other.words.size)
        for (i in 0 until n) {
            words[i] = words[i] or other.words[i]
        }
    }

    /** Returns `true` if no bits are set. */
    public fun isEmpty(): Boolean = words.all { it == 0L }

    /** Returns a [DocIdSetIterator] over all set bit indices in ascending order. */
    public fun iterator(): DocIdSetIterator {
        var firstSet = 0
        while (firstSet < words.size && words[firstSet] == 0L) firstSet++
        if (firstSet == words.size) return DocIdSetIterator.empty()

        return object : DocIdSetIterator() {
            private var curDoc = -1

            override fun docID(): Int = curDoc

            override fun nextDoc(): Int = advance(curDoc + 1)

            override fun advance(target: Int): Int {
                if (target >= numBits) {
                    curDoc = NO_MORE_DOCS
                    return NO_MORE_DOCS
                }
                var wordIdx = target ushr 6
                if (wordIdx >= words.size) {
                    curDoc = NO_MORE_DOCS
                    return NO_MORE_DOCS
                }
                var word = words[wordIdx] ushr (target and 63)
                if (word != 0L) {
                    curDoc = target + word.countTrailingZeroBits()
                    return if (curDoc < numBits) curDoc else NO_MORE_DOCS.also { curDoc = it }
                }
                while (++wordIdx < words.size) {
                    word = words[wordIdx]
                    if (word != 0L) {
                        curDoc = (wordIdx shl 6) + word.countTrailingZeroBits()
                        return if (curDoc < numBits) curDoc else NO_MORE_DOCS.also { curDoc = it }
                    }
                }
                curDoc = NO_MORE_DOCS
                return NO_MORE_DOCS
            }

            override fun cost(): Long {
                var c = 0L
                for (w in words) c += w.countOneBits().toLong()
                return c
            }
        }
    }
}

internal fun scorerSupplierOf(scorer: Scorer): ScorerSupplier = object : ScorerSupplier() {
    override fun get(leadCost: Long): Scorer = scorer
    override fun cost(): Long = scorer.iterator().cost()
}

/**
 * Base [Query] over a [SpatialPrefixTree]-indexed field, matching Apache Lucene's
 * `org.apache.lucene.spatial.prefix.AbstractPrefixTreeQuery`.
 */
public abstract class AbstractPrefixTreeQuery(
    public val queryShape: Shape,
    public val fieldName: String,
    public val grid: SpatialPrefixTree,
    public val detailLevel: Int,
) : Query {
    /** Evaluates matching local document IDs for segment [context], or `null` if none can match. */
    protected abstract fun getDocIdIterator(context: LeafReaderContext): DocIdSetIterator?

    override fun createWeight(
        searcher: IndexSearcher,
        scoreMode: ScoreMode,
        boost: Float,
    ): Weight = object : ConstantScoreWeight(this, boost) {
        override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier? {
            val disi = getDocIdIterator(context) ?: return null
            return scorerSupplierOf(ConstantScoreScorer(score(), scoreMode, disi))
        }

        override fun isCacheable(ctx: LeafReaderContext): Boolean = true
    }

    override fun visit(visitor: QueryVisitor) {
        if (visitor.acceptField(fieldName)) {
            visitor.visitLeaf(this)
        }
    }

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is AbstractPrefixTreeQuery &&
                this::class == other::class &&
                detailLevel == other.detailLevel &&
                fieldName == other.fieldName &&
                grid == other.grid &&
                queryShape == other.queryShape
            )

    override fun hashCode(): Int {
        var result = queryShape.hashCode()
        result = 31 * result + fieldName.hashCode()
        result = 31 * result + grid.hashCode()
        result = 31 * result + detailLevel
        return result
    }

    /** Per-segment terms traversal state shared across prefix-tree queries. */
    protected abstract inner class BaseTermsEnumTraverser(context: LeafReaderContext) {
        protected val context: LeafReaderContext = context
        protected val maxDoc: Int = context.reader.maxDoc
        protected val terms: Terms? = context.reader.terms(fieldName)
        protected val termsEnum: TermsEnum? = terms?.iterator()

        protected fun collectDocs(bitSet: SpatialBitSet) {
            val te = termsEnum ?: return
            val postings: PostingsEnum = te.postings(0)
            while (true) {
                val doc = postings.nextDoc()
                if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                bitSet.set(doc)
            }
        }
    }
}

/**
 * Recursive divide-and-conquer / scan visitor template over a [SpatialPrefixTree], matching Apache
 * Lucene's `org.apache.lucene.spatial.prefix.AbstractVisitingPrefixTreeQuery`.
 */
public abstract class AbstractVisitingPrefixTreeQuery(
    queryShape: Shape,
    fieldName: String,
    grid: SpatialPrefixTree,
    detailLevel: Int,
    prefixGridScanLevel: Int,
) : AbstractPrefixTreeQuery(queryShape, fieldName, grid, detailLevel) {
    protected val prefixGridScanLevel: Int =
        max(0, min(prefixGridScanLevel, grid.getMaxLevels() - 1))

    /** Tree cursor node used during divide-and-conquer traversal. */
    protected class VNode(public val parent: VNode?) {
        public var children: MutableIterator<VNode>? = null
        public lateinit var cell: Cell

        public fun reset(cell: Cell) {
            this.cell = cell
            this.children = null
        }
    }

    /** Per-segment visitor template executing divide-and-conquer until [prefixGridScanLevel]. */
    protected abstract inner class VisitorTemplate(
        context: LeafReaderContext,
    ) : BaseTermsEnumTraverser(context) {
        private var curVNode: VNode? = null
        private var thisTerm: String? = null
        private var indexedCell: Cell? = null

        /** Executes traversal over the segment and returns the resulting document iterator. */
        public fun getDocIdIterator(): DocIdSetIterator? {
            val te = termsEnum ?: return null
            if (!nextTerm(te)) return null

            val root = VNode(null).apply { reset(grid.getWorldCell()) }
            curVNode = root

            start()
            addIntersectingChildren(te)

            mainLoop@ while (thisTerm != null) {
                val current = curVNode!!
                val childIter = current.children
                if (childIter != null) {
                    preSiblings(current)
                    curVNode = childIter.next()
                } else {
                    var parent = current.parent
                    while (true) {
                        if (parent == null) break@mainLoop
                        val pChildren = parent.children
                        if (pChildren != null && pChildren.hasNext()) {
                            curVNode = pChildren.next()
                            break
                        } else {
                            postSiblings(parent)
                            parent.children = null
                            parent = parent.parent
                        }
                    }
                }

                val nodeCell = curVNode!!.cell
                val idxCell = indexedCell!!
                val cmp = idxCell.compareToNoLeaf(nodeCell)
                if (cmp > 0) continue
                if (cmp < 0) {
                    val status = te.seekCeil(nodeCell.getTokenStringNoLeaf())
                    if (status == SeekStatus.END) break
                    val t = te.term()
                    thisTerm = t
                    indexedCell = grid.readCell(t, indexedCell)
                    if (status == SeekStatus.NOT_FOUND) {
                        if (!indexedCell!!.isLeaf() || indexedCell!!.compareToNoLeaf(nodeCell) != 0) {
                            continue
                        }
                    }
                }

                if (indexedCell!!.isLeaf()) {
                    visitLeaf(indexedCell!!)
                    if (!nextTerm(te)) break
                    continue
                }

                val descend = visitPrefix(nodeCell)
                if (!nextTerm(te)) break
                if (indexedCell!!.isLeaf() && indexedCell!!.getLevel() == nodeCell.getLevel()) {
                    visitLeaf(indexedCell!!)
                    if (!nextTerm(te)) break
                }

                if (descend) {
                    addIntersectingChildren(te)
                }
            }

            return finish()
        }

        private fun addIntersectingChildren(te: TermsEnum) {
            val cell = curVNode!!.cell
            if (cell.getLevel() >= detailLevel) return
            if (cell.getLevel() >= prefixGridScanLevel) {
                scan(detailLevel, te)
            } else {
                val subIter = findSubCellsToVisit(cell)
                if (!subIter.hasNext()) return
                val childNode = VNode(curVNode)
                curVNode!!.children = object : MutableIterator<VNode> {
                    override fun hasNext(): Boolean = subIter.hasNext()
                    override fun next(): VNode = childNode.also { it.reset(subIter.next()) }
                    override fun remove() {}
                }
            }
        }

        protected open fun findSubCellsToVisit(cell: Cell): CellIterator =
            cell.getNextLevelCells(queryShape)

        protected open fun scan(scanDetailLevel: Int, te: TermsEnum) {
            val prefixCell = curVNode!!.cell
            while (prefixCell.isPrefixOf(indexedCell!!)) {
                val lvl = indexedCell!!.getLevel()
                if (lvl == scanDetailLevel || (lvl < scanDetailLevel && indexedCell!!.isLeaf())) {
                    visitScanned(indexedCell!!)
                }
                if (!nextTerm(te)) break
            }
        }

        private fun nextTerm(te: TermsEnum): Boolean {
            val next = te.next() ?: run {
                thisTerm = null
                return false
            }
            thisTerm = next
            indexedCell = grid.readCell(next, indexedCell)
            return true
        }

        protected abstract fun start()
        protected abstract fun finish(): DocIdSetIterator?
        protected abstract fun visitPrefix(cell: Cell): Boolean
        protected abstract fun visitLeaf(cell: Cell)

        protected open fun visitScanned(cell: Cell) {
            val rel = cell.getShape().relate(queryShape)
            if (rel.intersects()) {
                cell.setShapeRel(rel)
                if (cell.isLeaf()) visitLeaf(cell) else visitPrefix(cell)
            }
        }

        protected open fun preSiblings(vNode: VNode) {}
        protected open fun postSiblings(vNode: VNode) {}
    }
}

/**
 * Prefix-tree query matching documents whose indexed shape intersects [queryShape], matching Apache
 * Lucene's `org.apache.lucene.spatial.prefix.IntersectsPrefixTreeQuery`.
 */
public class IntersectsPrefixTreeQuery(
    queryShape: Shape,
    fieldName: String,
    grid: SpatialPrefixTree,
    detailLevel: Int,
    prefixGridScanLevel: Int,
) : AbstractVisitingPrefixTreeQuery(queryShape, fieldName, grid, detailLevel, prefixGridScanLevel) {
    override fun getDocIdIterator(context: LeafReaderContext): DocIdSetIterator? =
        object : VisitorTemplate(context) {
            private lateinit var results: SpatialBitSet

            override fun start() {
                results = SpatialBitSet(maxDoc)
            }

            override fun finish(): DocIdSetIterator? =
                if (results.isEmpty()) null else results.iterator()

            override fun visitPrefix(cell: Cell): Boolean {
                if (cell.getShapeRel() == SpatialRelation.WITHIN || cell.getLevel() == detailLevel) {
                    collectDocs(results)
                    return false
                }
                return true
            }

            override fun visitLeaf(cell: Cell) {
                collectDocs(results)
            }
        }.getDocIdIterator()

    override fun toString(): String =
        "IntersectsPrefixTreeQuery(fieldName=$fieldName,queryShape=$queryShape,detailLevel=$detailLevel,prefixGridScanLevel=$prefixGridScanLevel)"
}

/**
 * Prefix-tree query matching documents whose indexed shape lies within [queryShape], matching
 * Apache Lucene's `org.apache.lucene.spatial.prefix.WithinPrefixTreeQuery`.
 */
public class WithinPrefixTreeQuery(
    queryShape: Shape,
    fieldName: String,
    grid: SpatialPrefixTree,
    detailLevel: Int,
    prefixGridScanLevel: Int,
    queryBuffer: Double,
) : AbstractVisitingPrefixTreeQuery(queryShape, fieldName, grid, detailLevel, prefixGridScanLevel) {
    private val bufferedQueryShape: Shape? =
        if (queryBuffer == -1.0) null else bufferShape(queryShape, queryBuffer)

    private fun bufferShape(shape: Shape, distErr: Double): Shape {
        require(distErr > 0.0) { "distErr must be > 0, got $distErr" }
        val c = grid.getSpatialContext()
        return when (shape) {
            is Point -> c.getShapeFactory().circle(shape, distErr)
            is Circle -> {
                val r = shape.getRadius() + distErr
                if (c.isGeo() && r > 180.0) c.getWorldBounds()
                else c.getShapeFactory().circle(shape.getCenter(), r)
            }
            else -> shape.getBuffered(distErr, c)
        }
    }

    override fun getDocIdIterator(context: LeafReaderContext): DocIdSetIterator? =
        object : VisitorTemplate(context) {
            private lateinit var inside: SpatialBitSet
            private lateinit var outside: SpatialBitSet
            private var visitRelation: SpatialRelation = SpatialRelation.INTERSECTS

            override fun start() {
                inside = SpatialBitSet(maxDoc)
                outside = SpatialBitSet(maxDoc)
            }

            override fun finish(): DocIdSetIterator? {
                inside.andNot(outside)
                return if (inside.isEmpty()) null else inside.iterator()
            }

            override fun findSubCellsToVisit(cell: Cell): CellIterator =
                cell.getNextLevelCells(bufferedQueryShape)

            override fun visitPrefix(cell: Cell): Boolean {
                visitRelation = cell.getShape().relate(queryShape)
                if (cell.getLevel() == detailLevel) {
                    collectDocs(if (visitRelation.intersects()) inside else outside)
                    return false
                }
                if (visitRelation == SpatialRelation.WITHIN) {
                    collectDocs(inside)
                    return false
                }
                if (visitRelation == SpatialRelation.DISJOINT) {
                    collectDocs(outside)
                    return false
                }
                return true
            }

            override fun visitLeaf(cell: Cell) {
                if (allCellsIntersectQuery(cell)) {
                    collectDocs(inside)
                } else {
                    collectDocs(outside)
                }
            }

            private fun allCellsIntersectQuery(cell: Cell): Boolean {
                val rel = cell.getShape().relate(queryShape)
                if (cell.getLevel() >= detailLevel) return rel.intersects()
                if (rel == SpatialRelation.WITHIN) return true
                if (rel == SpatialRelation.DISJOINT) return false
                val sub = cell.getNextLevelCells(null)
                while (sub.hasNext()) {
                    if (!allCellsIntersectQuery(sub.next())) return false
                }
                return true
            }

            override fun visitScanned(cell: Cell) {
                visitLeaf(cell)
            }
        }.getDocIdIterator()

    override fun equals(other: Any?): Boolean {
        if (!super.equals(other)) return false
        other as WithinPrefixTreeQuery
        return bufferedQueryShape == other.bufferedQueryShape
    }

    override fun hashCode(): Int = 31 * super.hashCode() + (bufferedQueryShape?.hashCode() ?: 0)

    override fun toString(): String =
        "WithinPrefixTreeQuery(fieldName=$fieldName,queryShape=$queryShape,detailLevel=$detailLevel,prefixGridScanLevel=$prefixGridScanLevel)"
}

/**
 * Prefix-tree query matching documents whose indexed shape contains/covers [queryShape], matching
 * Apache Lucene's `org.apache.lucene.spatial.prefix.ContainsPrefixTreeQuery`.
 */
public class ContainsPrefixTreeQuery(
    queryShape: Shape,
    fieldName: String,
    grid: SpatialPrefixTree,
    detailLevel: Int,
    public val multiOverlappingIndexedShapes: Boolean = true,
) : AbstractPrefixTreeQuery(queryShape, fieldName, grid, detailLevel) {
    override fun getDocIdIterator(context: LeafReaderContext): DocIdSetIterator? {
        val te = context.reader.terms(fieldName)?.iterator() ?: return null
        val firstTerm = te.next() ?: return null
        var thisTerm: String? = firstTerm
        var indexedCell: Cell = grid.readCell(firstTerm, null)

        fun nextTerm(): Boolean {
            val n = te.next() ?: run {
                thisTerm = null
                return false
            }
            thisTerm = n
            indexedCell = grid.readCell(n, indexedCell)
            return true
        }

        fun seek(cell: Cell): Boolean {
            if (thisTerm == null) return false
            val cmp = indexedCell.compareToNoLeaf(cell)
            if (cmp > 0) return false
            if (cmp == 0) return true
            val status = te.seekCeil(cell.getTokenStringNoLeaf())
            if (status == SeekStatus.END) {
                thisTerm = null
                return false
            }
            val t = te.term()
            thisTerm = t
            indexedCell = grid.readCell(t, indexedCell)
            return status == SeekStatus.FOUND || (indexedCell.isLeaf() && indexedCell.compareToNoLeaf(cell) == 0)
        }

        fun collectSet(accept: SpatialBitSet?): SpatialBitSet? {
            var set: SpatialBitSet? = null
            val postings = te.postings(0)
            while (true) {
                val d = postings.nextDoc()
                if (d == DocIdSetIterator.NO_MORE_DOCS) break
                if (accept != null && !accept.get(d)) continue
                if (set == null) set = SpatialBitSet(context.reader.maxDoc)
                set.set(d)
            }
            return set
        }

        fun getLeafDocs(cell: Cell, accept: SpatialBitSet?): SpatialBitSet? {
            if (!indexedCell.isLeaf()) {
                if (!nextTerm() || !indexedCell.isLeaf() || indexedCell.getLevel() != cell.getLevel()) {
                    return null
                }
            }
            val res = collectSet(accept)
            nextTerm()
            return res
        }

        fun getDocs(cell: Cell, accept: SpatialBitSet?): SpatialBitSet? {
            return if (indexedCell.isLeaf()) {
                collectSet(accept).also { nextTerm() }
            } else {
                val prefixDocs = collectSet(accept)
                if (!nextTerm()) return prefixDocs
                if (indexedCell.isLeaf() && indexedCell.compareToNoLeaf(cell) == 0) {
                    val leafDocs = collectSet(accept)
                    nextTerm()
                    when {
                        prefixDocs == null -> leafDocs
                        leafDocs == null -> prefixDocs
                        else -> prefixDocs.also { it.or(leafDocs) }
                    }
                } else {
                    prefixDocs
                }
            }
        }

        fun visit(cell: Cell, acceptContains: SpatialBitSet?): SpatialBitSet? {
            if (thisTerm == null) return null
            var curAccept = acceptContains
            var combinedSub: SpatialBitSet? = null
            val filter = if (cell.getLevel() != 0 &&
                (cell.getShapeRel() == null || cell.getShapeRel() == SpatialRelation.WITHIN)
            ) {
                null
            } else {
                queryShape
            }
            val subCells = cell.getNextLevelCells(filter)
            while (subCells.hasNext()) {
                val sub = subCells.next()
                if (!seek(sub)) {
                    combinedSub = null
                } else if (sub.getLevel() == detailLevel) {
                    combinedSub = getDocs(sub, curAccept)
                } else if (!multiOverlappingIndexedShapes && sub.getShapeRel() == SpatialRelation.WITHIN) {
                    combinedSub = getLeafDocs(sub, curAccept)
                } else {
                    val leafDocs = getLeafDocs(sub, curAccept)
                    val subDocs = visit(sub, curAccept)
                    combinedSub = when {
                        leafDocs == null -> subDocs
                        subDocs == null -> leafDocs
                        else -> leafDocs.also { it.or(subDocs) }
                    }
                }
                if (combinedSub == null) break
                curAccept = combinedSub
            }
            return combinedSub
        }

        val res = visit(grid.getWorldCell(), null) ?: return null
        return if (res.isEmpty()) null else res.iterator()
    }

    override fun equals(other: Any?): Boolean {
        if (!super.equals(other)) return false
        return multiOverlappingIndexedShapes == (other as ContainsPrefixTreeQuery).multiOverlappingIndexedShapes
    }

    override fun hashCode(): Int = 31 * super.hashCode() + multiOverlappingIndexedShapes.hashCode()

    override fun toString(): String =
        "ContainsPrefixTreeQuery(fieldName=$fieldName,queryShape=$queryShape,detailLevel=$detailLevel,multiOverlappingIndexedShapes=$multiOverlappingIndexedShapes)"
}
