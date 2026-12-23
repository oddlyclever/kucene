package com.oddlyclever.kucene.analysis.morph

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Lattice node position storing backpointers to all surviving partial best paths ending at [pos],
 * matching Apache Lucene's `Viterbi.Position`.
 */
public open class ViterbiPosition {
    internal var pos: Int = 0
    internal var count: Int = 0

    internal var costs: IntArray = IntArray(8)
    internal var lastRightIds: IntArray = IntArray(8)
    internal var backPositions: IntArray = IntArray(8)
    internal var backWordPositions: IntArray = IntArray(8)
    internal var backIndices: IntArray = IntArray(8)
    internal var backIds: IntArray = IntArray(8)
    internal var backTypes: Array<MorphTokenType?> = arrayOfNulls(8)

    internal open fun grow() {
        val newLen = costs.size * 2
        costs = costs.copyOf(newLen)
        lastRightIds = lastRightIds.copyOf(newLen)
        backPositions = backPositions.copyOf(newLen)
        backWordPositions = backWordPositions.copyOf(newLen)
        backIndices = backIndices.copyOf(newLen)
        backIds = backIds.copyOf(newLen)
        backTypes = backTypes.copyOf(newLen)
    }

    /** Appends an incoming arc to this position. */
    public fun add(
        cost: Int,
        lastRightId: Int,
        backPos: Int,
        backWordPos: Int,
        backIndex: Int,
        backId: Int,
        backType: MorphTokenType,
    ) {
        if (count == costs.size) {
            grow()
        }
        costs[count] = cost
        lastRightIds[count] = lastRightId
        backPositions[count] = backPos
        backWordPositions[count] = backWordPos
        backIndices[count] = backIndex
        backIds[count] = backId
        backTypes[count] = backType
        count++
    }

    /** Clears all incoming arcs at this position. */
    public open fun reset() {
        count = 0
    }

    /** Returns the absolute character buffer position represented by this node. */
    public fun getPos(): Int = pos

    /** Returns the number of live paths reaching this position. */
    public fun getCount(): Int = count

    /** Sets the number of live paths reaching this position. */
    public fun setCount(count: Int) {
        this.count = count
    }

    /** Returns the accumulated minimum cost of incoming path [index]. */
    public fun getCost(index: Int): Int = costs[index]

    /** Returns the backpointer position of incoming path [index]. */
    public fun getBackPos(index: Int): Int = backPositions[index]

    /** Returns the actual word start position (excluding whitespace prefix) of incoming path [index]. */
    public fun getBackWordPos(index: Int): Int = backWordPositions[index]

    /** Returns the word dictionary ID of incoming path [index]. */
    public fun getBackId(index: Int): Int = backIds[index]

    /** Returns the word dictionary ID of incoming path [index] (matching Lucene's `getBackID`). */
    public fun getBackID(index: Int): Int = getBackId(index)

    /** Returns the path slot index at the backpointer position of incoming path [index]. */
    public fun getBackIndex(index: Int): Int = backIndices[index]

    /** Returns the [MorphTokenType] of incoming path [index]. */
    public fun getBackType(index: Int): MorphTokenType = backTypes[index]!!

    /** Returns the right context ID produced by incoming path [index]. */
    public fun getLastRightId(index: Int): Int = lastRightIds[index]

    /** Returns the right context ID produced by incoming path [index] (matching Lucene's `getLastRightID`). */
    public fun getLastRightID(index: Int): Int = getLastRightId(index)
}

/** Alias for [ViterbiNBest.PositionNBest] matching `org.apache.lucene.analysis.morph.ViterbiNBest.PositionNBest`. */
public typealias ViterbiPositionNBest = ViterbiNBest.PositionNBest

/** Alias for [Viterbi.WrappedPositionArray] matching `org.apache.lucene.analysis.morph.Viterbi.WrappedPositionArray`. */
public typealias ViterbiPositionArray<U> = Viterbi.WrappedPositionArray<U>

/** Alias for [ViterbiNBest.Lattice] matching `org.apache.lucene.analysis.morph.ViterbiNBest.Lattice`. */
public typealias ViterbiLattice<U> = ViterbiNBest.Lattice<U>

/**
 * Abstract Viterbi dynamic programming search engine over character sequences, matching Apache
 * Lucene's `org.apache.lucene.analysis.morph.Viterbi`.
 */
public abstract class Viterbi<T : MorphToken, U : ViterbiPosition> protected constructor(
    private val systemMatcher: MorphPrefixMatcher,
    private val systemDictionary: MorphDictionary<out MorphData>,
    private val userMatcher: MorphPrefixMatcher?,
    private val userDictionary: MorphDictionary<out MorphData>?,
    protected val costs: ConnectionCosts,
    positionFactory: () -> U,
) {
    /**
     * Circular power-of-two ring buffer holding [ViterbiPosition] instances indexed by input offset,
     * matching Apache Lucene's `Viterbi.WrappedPositionArray`.
     */
    public class WrappedPositionArray<U : ViterbiPosition>(
        private val factory: () -> U,
    ) {
        private var positions: Array<ViterbiPosition?> = Array(8) { idx ->
            factory().also { it.pos = idx }
        }
        private var nextWrite: Int = 0
        internal var nextPos: Int = 0
        private var count: Int = 0

        /** Resets all positions and cursor pointers to the beginning of an input buffer. */
        public fun reset() {
            nextWrite--
            while (count > 0) {
                if (nextWrite == -1) {
                    nextWrite = positions.size - 1
                }
                positions[nextWrite--]!!.reset()
                count--
            }
            nextWrite = 0
            nextPos = 0
            count = 0
        }

        /** Returns the position object for [pos], growing and advancing the ring buffer as needed. */
        @Suppress("UNCHECKED_CAST")
        public fun get(pos: Int): U {
            while (pos >= nextPos) {
                if (count == positions.size) {
                    val newPositions = arrayOfNulls<ViterbiPosition>(positions.size * 2)
                    positions.copyInto(newPositions, destinationOffset = 0, startIndex = nextWrite, endIndex = positions.size)
                    positions.copyInto(newPositions, destinationOffset = positions.size - nextWrite, startIndex = 0, endIndex = nextWrite)
                    for (i in positions.size until newPositions.size) {
                        newPositions[i] = factory()
                    }
                    nextWrite = positions.size
                    positions = newPositions
                }
                if (nextWrite == positions.size) {
                    nextWrite = 0
                }
                val slot = positions[nextWrite++]!!
                require(slot.count == 0) { "Slot at write cursor was not reset before reuse" }
                slot.pos = nextPos++
                count++
            }
            require(inBounds(pos)) { "Position $pos out of bounds (nextPos=$nextPos, count=$count)" }
            val index = getIndex(pos)
            return positions[index] as U
        }

        /** Frees circular buffer slots strictly before [pos]. */
        public fun freeBefore(pos: Int) {
            val toFree = count - (nextPos - pos)
            var index = nextWrite - count
            if (index < 0) {
                index += positions.size
            }
            for (i in 0 until toFree) {
                if (index == positions.size) {
                    index = 0
                }
                positions[index]!!.reset()
                index++
            }
            count -= toFree
        }

        internal fun inBounds(pos: Int): Boolean = pos < nextPos && pos >= nextPos - count

        private fun getIndex(pos: Int): Int {
            var index = nextWrite - (nextPos - pos)
            if (index < 0) index += positions.size
            return index
        }
    }

    /** Circular array of active lattice positions. */
    protected val positions: WrappedPositionArray<U> = WrappedPositionArray(positionFactory)

    /** Current input sequence being analyzed. */
    protected var input: CharSequence = ""
        private set

    /** Pending output tokens accumulated during backtracing (in reverse order of emission). */
    public val pending: MutableList<T> = ArrayList()

    /** True once the input sequence has been exhausted. */
    public var end: Boolean = false
        protected set

    /** Last buffer offset at which a frontier/safety backtrace occurred. */
    protected var lastBackTracePos: Int = 0

    /** Current cursor position inside [input]. */
    public var pos: Int = 0
        protected set

    /** Enables N-best lattice output when configured via subclasses. */
    public var outputNBest: Boolean = false
        protected set

    /** When `true`, skips single leading spaces before tokens and passes space counts to [computeSpacePenalty]. */
    protected var enableSpacePenaltyFactor: Boolean = false

    /** When `true`, only the longest user-dictionary match at each position is added to the lattice. */
    protected var outputLongestUserEntryOnly: Boolean = false

    /** Resets internal state and prepares to segment [text]. */
    public fun resetInput(text: CharSequence) {
        input = text
        resetState()
    }

    /** Resets the backing character input buffer to empty or [text], matching `Viterbi.resetBuffer`. */
    public open fun resetBuffer(text: CharSequence = "") {
        input = text
    }

    /** Clears pending tokens and initializes the BOS sentinel at position `0`. */
    public open fun resetState() {
        positions.reset()
        pending.clear()
        end = false
        lastBackTracePos = 0
        pos = 0
        val posData = positions.get(0)
        posData.reset()
        posData.add(
            cost = 0,
            lastRightId = 0,
            backPos = -1,
            backWordPos = -1,
            backIndex = -1,
            backId = -1,
            backType = MorphTokenType.KNOWN,
        )
    }

    /**
     * Advances forward through [input] until a deterministic frontier, [MAX_BACKTRACE_GAP], or
     * end-of-input produces pending tokens.
     */
    public fun forward() {
        var unknownWordEndIndex = -1
        var userWordMaxPosAhead = -1

        while (pos < input.length) {
            val posData = positions.get(pos)
            val isFrontier = positions.nextPos == pos + 1

            if (posData.count == 0) {
                pos++
                continue
            }

            if (pos > lastBackTracePos && posData.count == 1 && isFrontier) {
                if (outputNBest) {
                    backtraceNBest(posData, useEOS = false)
                }
                backtrace(posData, 0)
                if (outputNBest) {
                    fixupPendingList()
                }
                posData.costs[0] = 0
                if (pending.isNotEmpty()) {
                    return
                }
            }

            if (pos - lastBackTracePos >= MAX_BACKTRACE_GAP) {
                var leastIdx = -1
                var leastCost = Int.MAX_VALUE
                var leastPosData: U? = null
                for (pos2 in pos until positions.nextPos) {
                    val posData2 = positions.get(pos2)
                    for (idx in 0 until posData2.count) {
                        val c = posData2.costs[idx]
                        if (c < leastCost) {
                            leastCost = c
                            leastIdx = idx
                            leastPosData = posData2
                        }
                    }
                }
                val bestPos = leastPosData!!
                if (outputNBest) {
                    backtraceNBest(bestPos, useEOS = false)
                }
                for (pos2 in pos until positions.nextPos) {
                    val posData2 = positions.get(pos2)
                    if (posData2 !== bestPos) {
                        posData2.reset()
                    } else {
                        if (leastIdx != 0) {
                            posData2.costs[0] = posData2.costs[leastIdx]
                            posData2.lastRightIds[0] = posData2.lastRightIds[leastIdx]
                            posData2.backPositions[0] = posData2.backPositions[leastIdx]
                            posData2.backWordPositions[0] = posData2.backWordPositions[leastIdx]
                            posData2.backIndices[0] = posData2.backIndices[leastIdx]
                            posData2.backIds[0] = posData2.backIds[leastIdx]
                            posData2.backTypes[0] = posData2.backTypes[leastIdx]
                        }
                        posData2.count = 1
                    }
                }
                backtrace(bestPos, 0)
                if (outputNBest) {
                    fixupPendingList()
                }
                for (k in 0 until bestPos.count) {
                    bestPos.costs[k] = 0
                }
                if (pos != bestPos.pos) {
                    pos = bestPos.pos
                }
                if (pending.isNotEmpty()) {
                    return
                } else {
                    continue
                }
            }

            if (enableSpacePenaltyFactor && input[pos].category == CharCategory.SPACE_SEPARATOR) {
                if (pos + 1 >= input.length) {
                    // keep pos unchanged
                } else {
                    pos++
                }
            }

            var anyMatches = false
            if (userMatcher != null && userDictionary != null) {
                var maxPosAhead = -1
                userMatcher.matchPrefixes(input, pos) { endPos, wordIds ->
                    anyMatches = true
                    if (endPos - 1 > maxPosAhead) {
                        maxPosAhead = endPos - 1
                    }
                    if (!outputLongestUserEntryOnly) {
                        val morphData = userDictionary.getMorphAttributes()
                        for (id in wordIds) {
                            add(morphData, posData, pos, endPos, id, MorphTokenType.USER, addPenalty = false)
                        }
                    }
                }
                if (anyMatches && maxPosAhead > userWordMaxPosAhead) {
                    if (outputLongestUserEntryOnly) {
                        val morphData = userDictionary.getMorphAttributes()
                        userMatcher.matchPrefixes(input, pos) { endPos, wordIds ->
                            if (endPos - 1 == maxPosAhead) {
                                for (id in wordIds) {
                                    add(morphData, posData, pos, endPos, id, MorphTokenType.USER, addPenalty = false)
                                }
                            }
                        }
                    }
                    userWordMaxPosAhead = maxOf(userWordMaxPosAhead, maxPosAhead)
                }
            }

            if (!anyMatches) {
                val morphData = systemDictionary.getMorphAttributes()
                systemMatcher.matchPrefixes(input, pos) { endPos, wordIds ->
                    for (id in wordIds) {
                        add(morphData, posData, pos, endPos, id, MorphTokenType.KNOWN, addPenalty = false)
                        anyMatches = true
                    }
                }
            }

            if (!shouldSkipProcessUnknownWord(unknownWordEndIndex, posData)) {
                val unknownWordLength = processUnknownWord(anyMatches, posData)
                unknownWordEndIndex = posData.pos + unknownWordLength
            }
            pos++
        }

        end = true
        if (pos > 0) {
            val endPosData = positions.get(pos)
            var leastCost = Int.MAX_VALUE
            var leastIdx = -1
            for (idx in 0 until endPosData.count) {
                val cost = endPosData.costs[idx] + costs.get(endPosData.lastRightIds[idx], 0)
                if (cost < leastCost) {
                    leastCost = cost
                    leastIdx = idx
                }
            }
            if (outputNBest) {
                backtraceNBest(endPosData, useEOS = true)
            }
            backtrace(endPosData, leastIdx)
            if (outputNBest) {
                fixupPendingList()
            }
        }
    }

    /** Returns `true` to skip unknown word generation at [posData] because an earlier unknown word still spans past it. */
    protected open fun shouldSkipProcessUnknownWord(unknownWordEndIndex: Int, posData: U): Boolean =
        unknownWordEndIndex > posData.pos

    /** Adds unknown word candidates starting at [posData], returning the grouped unknown word character length. */
    protected abstract fun processUnknownWord(anyMatches: Boolean, posData: U): Int

    /** Backtraces the minimum-cost path ending at `(endPosData, fromIdx)` into [pending]. */
    protected abstract fun backtrace(endPosData: U, fromIdx: Int)

    /** Backtraces all paths within the N-best cost delta from `(endPosData)`. */
    protected open fun backtraceNBest(endPosData: U, useEOS: Boolean) {
        throw UnsupportedOperationException("N-best backtracing not supported")
    }

    /** Deduplicates and computes `positionLength` across [pending] after an N-best backtrace. */
    protected open fun fixupPendingList() {
        throw UnsupportedOperationException("N-best fixup not supported")
    }

    /** Adds an arc ending at [endPos] from [fromPosData] using [morphData] entry [wordId]. */
    protected fun add(
        morphData: MorphData,
        fromPosData: U,
        wordPos: Int,
        endPos: Int,
        wordId: Int,
        type: MorphTokenType,
        addPenalty: Boolean,
    ) {
        val wordCost = morphData.getWordCost(wordId)
        val leftId = morphData.getLeftId(wordId)
        var leastCost = Int.MAX_VALUE
        var leastIdx = -1
        for (idx in 0 until fromPosData.count) {
            val numSpaces = wordPos - fromPosData.pos
            val cost = fromPosData.costs[idx] +
                costs.get(fromPosData.lastRightIds[idx], leftId) +
                computeSpacePenalty(morphData, wordId, numSpaces)
            if (cost < leastCost) {
                leastCost = cost
                leastIdx = idx
            }
        }
        leastCost += wordCost
        if (addPenalty && type != MorphTokenType.USER) {
            leastCost += computePenalty(fromPosData.pos, endPos - fromPosData.pos)
        }
        positions.get(endPos).add(
            cost = leastCost,
            lastRightId = morphData.getRightId(wordId),
            backPos = fromPosData.pos,
            backWordPos = wordPos,
            backIndex = leastIdx,
            backId = wordId,
            backType = type,
        )
    }

    /** Returns an optional transition penalty for leading spaces before a token. */
    protected open fun computeSpacePenalty(morphData: MorphData, wordId: Int, numSpaces: Int): Int = 0

    /** Returns an optional length penalty for unknown tokens spanning `[pos, pos + length)`. */
    protected open fun computePenalty(pos: Int, length: Int): Int = 0

    public companion object {
        /** Safety bound on candidate unknown word length (`1024`). */
        public const val MAX_UNKNOWN_WORD_LENGTH: Int = 1024

        private const val MAX_BACKTRACE_GAP: Int = 1024
    }
}

/**
 * [Viterbi] subclass supporting N-best alternative path generation via a forward/backward
 * [Lattice], matching Apache Lucene's `org.apache.lucene.analysis.morph.ViterbiNBest`.
 */
public abstract class ViterbiNBest<T : MorphToken, U : MorphData> protected constructor(
    systemMatcher: MorphPrefixMatcher,
    systemDictionary: MorphDictionary<out MorphData>,
    userMatcher: MorphPrefixMatcher?,
    userDictionary: MorphDictionary<out MorphData>?,
    costs: ConnectionCosts,
) : Viterbi<T, ViterbiNBest.PositionNBest>(
    systemMatcher = systemMatcher,
    systemDictionary = systemDictionary,
    userMatcher = userMatcher,
    userDictionary = userDictionary,
    costs = costs,
    positionFactory = { PositionNBest() },
) {
    /**
     * Extended [ViterbiPosition] recording forward links used for N-best lattice construction,
     * matching Apache Lucene's `ViterbiNBest.PositionNBest`.
     */
    public class PositionNBest : ViterbiPosition() {
        internal var forwardCount: Int = 0
        internal var forwardPos: IntArray = IntArray(8)
        internal var forwardId: IntArray = IntArray(8)
        internal var forwardIndex: IntArray = IntArray(8)
        internal var forwardType: Array<MorphTokenType?> = arrayOfNulls(8)

        private fun growForward() {
            val newLen = forwardPos.size * 2
            forwardPos = forwardPos.copyOf(newLen)
            forwardId = forwardId.copyOf(newLen)
            forwardIndex = forwardIndex.copyOf(newLen)
            forwardType = forwardType.copyOf(newLen)
        }

        /** Appends a forward arc link from this position. */
        public fun addForward(
            forwardPosValue: Int,
            forwardIndexValue: Int,
            forwardIdValue: Int,
            forwardTypeValue: MorphTokenType,
        ) {
            if (forwardCount == forwardPos.size) {
                growForward()
            }
            forwardPos[forwardCount] = forwardPosValue
            forwardIndex[forwardCount] = forwardIndexValue
            forwardId[forwardCount] = forwardIdValue
            forwardType[forwardCount] = forwardTypeValue
            forwardCount++
        }

        override fun reset() {
            super.reset()
            forwardCount = 0
        }

        /** Returns the count of forward arcs stored on this position. */
        public fun getForwardCount(): Int = forwardCount

        /** Sets the forward arc count. */
        public fun setForwardCount(forwardCount: Int) {
            this.forwardCount = forwardCount
        }

        /** Returns the [MorphTokenType] of forward arc [index]. */
        public fun getForwardType(index: Int): MorphTokenType = forwardType[index]!!

        /** Returns the word dictionary ID of forward arc [index]. */
        public fun getForwardId(index: Int): Int = forwardId[index]

        /** Returns the destination position of forward arc [index]. */
        public fun getForwardPos(index: Int): Int = forwardPos[index]
    }

    /**
     * Forward/backward cost lattice constructed over a [ViterbiNBest] segment for exact N-best
     * path enumeration and `probeDelta` queries, matching Apache Lucene's `ViterbiNBest.Lattice`.
     */
    public class Lattice<U : MorphData> {
        internal var rootBase: Int = 0
            private set
        private var rootSize: Int = 0
        private var lRoot: IntArray = IntArray(0)
        private var rRoot: IntArray = IntArray(0)

        private var nodeCount: Int = 0
        private var nodeDicType: Array<MorphTokenType?> = emptyArray()
        private var nodeWordId: IntArray = IntArray(0)
        private var nodeMark: IntArray = IntArray(0)
        private var nodeLeftId: IntArray = IntArray(0)
        private var nodeRightId: IntArray = IntArray(0)
        private var nodeWordCost: IntArray = IntArray(0)
        private var nodeLeftCost: IntArray = IntArray(0)
        private var nodeRightCost: IntArray = IntArray(0)
        private var nodeLeftNode: IntArray = IntArray(0)
        private var nodeRightNode: IntArray = IntArray(0)
        private var nodeLeft: IntArray = IntArray(0)
        private var nodeRight: IntArray = IntArray(0)
        private var nodeLeftChain: IntArray = IntArray(0)
        private var nodeRightChain: IntArray = IntArray(0)

        private var useEOS: Boolean = false
        private var dictionaryMap: Map<MorphTokenType, MorphDictionary<out U>> = emptyMap()

        /** Returns the relative left offset of [node]. */
        public fun getNodeLeft(node: Int): Int = nodeLeft[node]

        /** Returns the relative right offset of [node]. */
        public fun getNodeRight(node: Int): Int = nodeRight[node]

        /** Returns the [MorphTokenType] of [node]. */
        public fun getNodeDicType(node: Int): MorphTokenType = nodeDicType[node]!!

        /** Returns the dictionary word ID of [node]. */
        public fun getNodeWordId(node: Int): Int = nodeWordId[node]

        /** Returns the buffer offset of the lattice origin (`rootBase`). */
        public fun getRootBase(): Int = rootBase

        private fun setupRoot(baseOffset: Int, lastOffset: Int) {
            val size = lastOffset - baseOffset + 1
            if (lRoot.size < size) {
                lRoot = IntArray(size)
                rRoot = IntArray(size)
            }
            lRoot.fill(-1, 0, size)
            rRoot.fill(-1, 0, size)
            rootSize = size
            rootBase = baseOffset
        }

        private fun reserve(n: Int) {
            if (nodeWordId.size >= n) return
            nodeDicType = arrayOfNulls(n)
            nodeWordId = IntArray(n)
            nodeMark = IntArray(n)
            nodeLeftId = IntArray(n)
            nodeRightId = IntArray(n)
            nodeWordCost = IntArray(n)
            nodeLeftCost = IntArray(n)
            nodeRightCost = IntArray(n)
            nodeLeftNode = IntArray(n)
            nodeRightNode = IntArray(n)
            nodeLeft = IntArray(n)
            nodeRight = IntArray(n)
            nodeLeftChain = IntArray(n)
            nodeRightChain = IntArray(n)
        }

        private fun addNode(dicType: MorphTokenType, wordId: Int, left: Int, right: Int): Int {
            val node = nodeCount++
            nodeDicType[node] = dicType
            nodeWordId[node] = wordId
            nodeMark[node] = 0
            if (wordId < 0) {
                nodeWordCost[node] = 0
                nodeLeftCost[node] = 0
                nodeRightCost[node] = 0
                nodeLeftId[node] = 0
                nodeRightId[node] = 0
            } else {
                val dic = dictionaryMap.getValue(dicType)
                nodeWordCost[node] = dic.getWordCost(wordId)
                nodeLeftId[node] = dic.getLeftId(wordId)
                nodeRightId[node] = dic.getRightId(wordId)
            }
            nodeLeft[node] = left
            nodeRight[node] = right
            if (left >= 0) {
                nodeLeftChain[node] = lRoot[left]
                lRoot[left] = node
            } else {
                nodeLeftChain[node] = -1
            }
            if (right >= 0) {
                nodeRightChain[node] = rRoot[right]
                rRoot[right] = node
            } else {
                nodeRightChain[node] = -1
            }
            return node
        }

        internal fun setup(
            dictionaryMap: Map<MorphTokenType, MorphDictionary<out U>>,
            positions: WrappedPositionArray<PositionNBest>,
            prevOffset: Int,
            endOffset: Int,
            useEOS: Boolean,
        ) {
            this.dictionaryMap = dictionaryMap
            this.useEOS = useEOS
            setupRoot(prevOffset, endOffset)
            var posCount = 2
            for (i in prevOffset + 1..endOffset) {
                posCount += positions.get(i).count
            }
            reserve(posCount)
            nodeCount = 0

            val first = positions.get(prevOffset)
            addNode(first.getBackType(0), first.getBackId(0), -1, 0) // node 0 = BOS
            addNode(MorphTokenType.KNOWN, -1, endOffset - rootBase, -1) // node 1 = EOS

            for (offset in endOffset downTo prevOffset + 1) {
                val right = offset - rootBase
                if (lRoot[right] >= 0) {
                    val p = positions.get(offset)
                    for (i in 0 until p.count) {
                        addNode(p.getBackType(i), p.getBackId(i), p.getBackPos(i) - rootBase, right)
                    }
                }
            }
        }

        internal fun markUnreachable() {
            for (index in 1 until rootSize - 1) {
                if (rRoot[index] < 0) {
                    var node = lRoot[index]
                    while (node >= 0) {
                        nodeMark[node] = -1
                        node = nodeLeftChain[node]
                    }
                }
            }
        }

        private fun connectionCost(costs: ConnectionCosts, left: Int, right: Int): Int {
            val leftId = nodeLeftId[right]
            return if (leftId == 0 && !useEOS) 0 else costs.get(nodeRightId[left], leftId)
        }

        internal fun calcLeftCost(costs: ConnectionCosts) {
            for (index in 0 until rootSize) {
                var node = lRoot[index]
                while (node >= 0) {
                    if (nodeMark[node] >= 0) {
                        var leastNode = -1
                        var leastCost = Int.MAX_VALUE
                        var leftNode = rRoot[index]
                        while (leftNode >= 0) {
                            if (nodeMark[leftNode] >= 0) {
                                val cost = nodeLeftCost[leftNode] +
                                    nodeWordCost[leftNode] +
                                    connectionCost(costs, leftNode, node)
                                if (cost < leastCost) {
                                    leastCost = cost
                                    leastNode = leftNode
                                }
                            }
                            leftNode = nodeRightChain[leftNode]
                        }
                        nodeLeftNode[node] = leastNode
                        nodeLeftCost[node] = leastCost
                    }
                    node = nodeLeftChain[node]
                }
            }
        }

        internal fun calcRightCost(costs: ConnectionCosts) {
            for (index in rootSize - 1 downTo 0) {
                var node = rRoot[index]
                while (node >= 0) {
                    if (nodeMark[node] >= 0) {
                        var leastNode = -1
                        var leastCost = Int.MAX_VALUE
                        var rightNode = lRoot[index]
                        while (rightNode >= 0) {
                            if (nodeMark[rightNode] >= 0) {
                                val cost = nodeRightCost[rightNode] +
                                    nodeWordCost[rightNode] +
                                    connectionCost(costs, node, rightNode)
                                if (cost < leastCost) {
                                    leastCost = cost
                                    leastNode = rightNode
                                }
                            }
                            rightNode = nodeLeftChain[rightNode]
                        }
                        nodeRightNode[node] = leastNode
                        nodeRightCost[node] = leastCost
                    }
                    node = nodeRightChain[node]
                }
            }
        }

        internal fun bestCost(): Int = nodeLeftCost[1]

        /** Returns the total cost of paths passing through [node]. */
        public fun cost(node: Int): Int = nodeLeftCost[node] + nodeWordCost[node] + nodeRightCost[node]

        private fun markSameSpanNode(refNode: Int, value: Int) {
            val left = nodeLeft[refNode]
            val right = nodeRight[refNode]
            var node = lRoot[left]
            while (node >= 0) {
                if (nodeRight[node] == right) {
                    nodeMark[node] = value
                }
                node = nodeLeftChain[node]
            }
        }

        internal fun bestPathNodeList(): IntArray {
            val list = ArrayList<Int>()
            var node = nodeRightNode[0]
            while (node != 1) {
                list.add(node)
                markSameSpanNode(node, 1)
                node = nodeRightNode[node]
            }
            return list.toIntArray()
        }

        internal fun nBestNodeList(n: Int): IntArray {
            val list = ArrayList<Int>()
            var leastCost = Int.MAX_VALUE
            var leastLeft = -1
            var leastRight = -1
            for (node in 2 until nodeCount) {
                if (nodeMark[node] == 0) {
                    val c = cost(node)
                    if (c < leastCost) {
                        leastCost = c
                        leastLeft = nodeLeft[node]
                        leastRight = nodeRight[node]
                        list.clear()
                        list.add(node)
                    } else if (c == leastCost && (nodeLeft[node] != leastLeft || nodeRight[node] != leastRight)) {
                        list.add(node)
                    }
                }
            }
            for (node in list) {
                markSameSpanNode(node, n)
            }
            return list.toIntArray()
        }

        /** Returns the minimum cost difference relative to [bestCost] for a token spanning `[start, end)`. */
        public fun probeDelta(start: Int, end: Int): Int {
            val left = start - rootBase
            val right = end - rootBase
            if (left < 0 || rootSize < right) return Int.MAX_VALUE
            var probedCost = Int.MAX_VALUE
            var node = lRoot[left]
            while (node >= 0) {
                if (nodeRight[node] == right) {
                    probedCost = minOf(probedCost, cost(node))
                }
                node = nodeLeftChain[node]
            }
            return probedCost - bestCost()
        }
    }

    /** Dictionaries keyed by [MorphTokenType] used by [lattice] cost lookups. */
    protected val dictionaryMap: MutableMap<MorphTokenType, MorphDictionary<out U>> = HashMap()

    /** Most recently constructed N-best lattice segment. */
    protected var lattice: Lattice<U>? = null

    private var nBestCost: Int = 0

    /** Sets the allowable cost delta above the best path for emitting alternative N-best tokens. */
    public fun setNBestCost(value: Int) {
        nBestCost = value
        outputNBest = nBestCost > 0
    }

    /** Returns the allowable cost delta for N-best token emission. */
    public fun getNBestCost(): Int = nBestCost

    /** Returns the base buffer offset of the current N-best lattice. */
    public fun getLatticeRootBase(): Int = lattice?.getRootBase() ?: 0

    /** Returns the cost difference over the best path for span `[start, end)` in the current lattice. */
    public fun probeDelta(start: Int, end: Int): Int = lattice?.probeDelta(start, end) ?: Int.MAX_VALUE

    /** Emits a token represented by [node] in the current [lattice] into [pending]. */
    protected abstract fun registerNode(node: Int)

    override fun backtraceNBest(endPosData: ViterbiPositionNBest, useEOS: Boolean) {
        val lat = lattice ?: ViterbiLattice<U>().also { lattice = it }
        val endPos = endPosData.pos
        lat.setup(dictionaryMap, positions, lastBackTracePos, endPos, useEOS)
        lat.markUnreachable()
        lat.calcLeftCost(costs)
        lat.calcRightCost(costs)

        val bestCost = lat.bestCost()
        for (node in lat.bestPathNodeList()) {
            registerNode(node)
        }
        var n = 2
        while (true) {
            val nbest = lat.nBestNodeList(n++)
            if (nbest.isEmpty()) break
            val c = lat.cost(nbest[0])
            if (bestCost + nBestCost < c) break
            for (node in nbest) {
                registerNode(node)
            }
        }
    }

    override fun fixupPendingList() {
        pending.sortWith { a, b ->
            val aOff = a.startOffset
            val bOff = b.startOffset
            if (aOff != bOff) {
                aOff.compareTo(bOff)
            } else {
                val aLen = a.length
                val bLen = b.length
                if (aLen != bLen) {
                    aLen.compareTo(bLen)
                } else {
                    b.type.ordinal.compareTo(a.type.ordinal)
                }
            }
        }

        var i = 1
        while (i < pending.size) {
            val a = pending[i - 1]
            val b = pending[i]
            if (a.startOffset == b.startOffset && a.length == b.length) {
                pending.removeAt(i)
                continue
            }
            i++
        }

        val boundarySet = HashSet<Int>()
        for (t in pending) {
            boundarySet.add(t.startOffset)
            boundarySet.add(t.startOffset + t.length)
        }
        val offsets = boundarySet.toIntArray().also { it.sort() }
        val offsetToPos = HashMap<Int, Int>(offsets.size)
        for (idx in offsets.indices) {
            offsetToPos[offsets[idx]] = idx
        }
        for (t in pending) {
            t.positionLength = offsetToPos.getValue(t.startOffset + t.length) - offsetToPos.getValue(t.startOffset)
        }
        pending.reverse()
    }
}

/**
 * Outputs Graphviz DOT syntax visualizing the Viterbi lattice and highlighting the winning path,
 * matching Apache Lucene's `org.apache.lucene.analysis.morph.GraphvizFormatter`.
 */
public class GraphvizFormatter<T : MorphData>(
    private val costs: ConnectionCosts,
) {
    /** Provider returning the dictionary associated with each [MorphTokenType]. */
    public fun interface DictionaryProvider<T : MorphData> {
        /** Returns the dictionary for [type]. */
        public fun get(type: MorphTokenType): MorphDictionary<out T>
    }

    private val bestPathMap = HashMap<String, String>()
    private val sb = StringBuilder().apply {
        append(formatHeader())
        append("  init [style=invis]\n")
        append("  init -> 0.0 [label=\"BOS\"]\n")
    }

    /** Finalizes and returns the Graphviz DOT graph string. */
    public fun finish(): String = sb.toString() + "}"

    /** Records an incremental backtrace segment spanning `[lastBackTracePos, endPosData.pos]`. */
    public fun onBacktrace(
        dictProvider: DictionaryProvider<T>,
        positions: ViterbiPositionArray<out ViterbiPosition>,
        lastBackTracePos: Int,
        endPosData: ViterbiPosition,
        fromIdx: Int,
        fragment: CharSequence,
        isEnd: Boolean,
    ) {
        setBestPathMap(positions, lastBackTracePos, endPosData, fromIdx)
        sb.append(formatNodes(dictProvider, positions, lastBackTracePos, endPosData, fragment))
        if (isEnd) {
            sb.append("  fini [style=invis]\n")
            sb.append("  ")
            sb.append(getNodeId(endPosData.pos, fromIdx))
            sb.append(" -> fini [label=\"EOS\"]")
        }
    }

    private fun setBestPathMap(
        positions: ViterbiPositionArray<out ViterbiPosition>,
        startPos: Int,
        endPosData: ViterbiPosition,
        fromIdx: Int,
    ) {
        bestPathMap.clear()
        var pos = endPosData.pos
        var bestIdx = fromIdx
        while (pos > startPos) {
            val posData = positions.get(pos)
            val backPos = posData.getBackPos(bestIdx)
            val backIdx = posData.getBackIndex(bestIdx)
            val toNodeId = getNodeId(pos, bestIdx)
            val fromNodeId = getNodeId(backPos, backIdx)
            bestPathMap[fromNodeId] = toNodeId
            pos = backPos
            bestIdx = backIdx
        }
    }

    private fun formatNodes(
        dictProvider: DictionaryProvider<T>,
        positions: ViterbiPositionArray<out ViterbiPosition>,
        startPos: Int,
        endPosData: ViterbiPosition,
        fragment: CharSequence,
    ): String {
        val out = StringBuilder()
        for (pos in startPos + 1..endPosData.pos) {
            val posData = positions.get(pos)
            for (idx in 0 until posData.count) {
                out.append("  ")
                out.append(getNodeId(pos, idx))
                out.append(" [label=\"")
                out.append(pos)
                out.append(": ")
                out.append(posData.getLastRightId(idx))
                out.append("\"]\n")
            }
        }
        for (pos in endPosData.pos downTo startPos + 1) {
            val posData = positions.get(pos)
            for (idx in 0 until posData.count) {
                val backPosData = positions.get(posData.getBackPos(idx))
                val toNodeId = getNodeId(pos, idx)
                val fromNodeId = getNodeId(posData.getBackPos(idx), posData.getBackIndex(idx))
                out.append("  ")
                out.append(fromNodeId)
                out.append(" -> ")
                out.append(toNodeId)

                val attrs = if (bestPathMap[fromNodeId] == toNodeId) {
                    " color=\"#40e050\" fontcolor=\"#40a050\" penwidth=3 fontsize=20"
                } else {
                    ""
                }
                val dict = dictProvider.get(posData.getBackType(idx))
                val wordCost = dict.getWordCost(posData.getBackId(idx))
                val bgCost = costs.get(
                    backPosData.getLastRightId(posData.getBackIndex(idx)),
                    dict.getLeftId(posData.getBackId(idx)),
                )
                val surface = fragment.substring(posData.getBackPos(idx), pos)
                out.append(" [label=\"")
                out.append(surface)
                out.append(' ')
                out.append(wordCost)
                if (bgCost >= 0) out.append('+')
                out.append(bgCost)
                out.append('"')
                out.append(attrs)
                out.append("]\n")
            }
        }
        return out.toString()
    }

    private fun formatHeader(): String =
        "digraph viterbi {\n" +
            "  graph [ fontsize=30 labelloc=\"t\" label=\"\" splines=true overlap=false rankdir = \"LR\"];\n" +
            "  edge [ fontname=\"Helvetica\" fontcolor=\"red\" color=\"#606060\" ]\n" +
            "  node [ style=\"filled\" fillcolor=\"#e8e8f0\" shape=\"Mrecord\" fontname=\"Helvetica\" ]\n"

    private fun getNodeId(pos: Int, idx: Int): String = "$pos.$idx"
}

/**
 * Pure Kotlin Multiplatform morphological [Analyzer] driven by a [ViterbiNBest] decoder over
 * [InMemoryMorphDictionary], [ConnectionCosts], and [CharacterDefinition].
 */
public class MorphTokenizer(
    public val systemDictionary: InMemoryMorphDictionary,
    public val connectionCosts: ConnectionCosts,
    public val characterDefinition: CharacterDefinition,
    public val unknownDictionary: InMemoryMorphDictionary,
    public val userDictionary: InMemoryMorphDictionary? = null,
    nBestCost: Int = 0,
    outputLongestUserEntryOnly: Boolean = false,
) : Analyzer {
    private val initialNBestCost: Int = nBestCost
    private val longestUserOnly: Boolean = outputLongestUserEntryOnly

    private inner class Runner(
        private val dotFormatter: GraphvizFormatter<InMemoryMorphDictionary.EntryData>?,
    ) : ViterbiNBest<MorphToken, InMemoryMorphDictionary.EntryData>(
        systemMatcher = systemDictionary,
        systemDictionary = systemDictionary,
        userMatcher = userDictionary,
        userDictionary = userDictionary,
        costs = connectionCosts,
    ) {
        init {
            dictionaryMap[MorphTokenType.KNOWN] = systemDictionary
            dictionaryMap[MorphTokenType.UNKNOWN] = unknownDictionary
            if (userDictionary != null) {
                dictionaryMap[MorphTokenType.USER] = userDictionary
            }
            outputLongestUserEntryOnly = longestUserOnly
            setNBestCost(initialNBestCost)
        }

        private val dictProvider = GraphvizFormatter.DictionaryProvider<InMemoryMorphDictionary.EntryData> { type ->
            dictionaryMap.getValue(type)
        }

        override fun processUnknownWord(anyMatches: Boolean, posData: ViterbiPositionNBest): Int {
            val firstCh = input[pos]
            if (!anyMatches || characterDefinition.isInvoke(firstCh)) {
                val categoryId = characterDefinition.getCharacterClass(firstCh)
                var unknownWordLength = 1
                if (characterDefinition.isGroup(firstCh)) {
                    var k = pos + 1
                    while (k < input.length &&
                        unknownWordLength < MAX_UNKNOWN_WORD_LENGTH &&
                        characterDefinition.getCharacterClass(input[k]) == categoryId
                    ) {
                        unknownWordLength++
                        k++
                    }
                }
                val wordIds = unknownDictionary.lookupWordIds(categoryId.toInt().toString())
                val unkMorph = unknownDictionary.getMorphAttributes()
                for (id in wordIds) {
                    add(
                        morphData = unkMorph,
                        fromPosData = posData,
                        wordPos = pos,
                        endPos = pos + unknownWordLength,
                        wordId = id,
                        type = MorphTokenType.UNKNOWN,
                        addPenalty = false,
                    )
                }
                return unknownWordLength
            }
            return 0
        }

        override fun registerNode(node: Int) {
            val lat = lattice!!
            val base = lat.rootBase
            val left = base + lat.getNodeLeft(node)
            val right = base + lat.getNodeRight(node)
            val type = lat.getNodeDicType(node)
            val slice = input.substring(left, right).toCharArray()
            pending.add(MorphToken(slice, 0, slice.size, left, right, type))
        }

        override fun backtrace(endPosData: ViterbiPositionNBest, fromIdx: Int) {
            val endPos = endPosData.pos
            dotFormatter?.onBacktrace(
                dictProvider = dictProvider,
                positions = positions,
                lastBackTracePos = lastBackTracePos,
                endPosData = endPosData,
                fromIdx = fromIdx,
                fragment = input,
                isEnd = end,
            )

            if (endPos == lastBackTracePos) {
                return
            }

            var posCursor = endPos
            var bestIdx = fromIdx
            while (posCursor > lastBackTracePos) {
                val posData = positions.get(posCursor)
                val backPos = posData.getBackPos(bestIdx)
                val backWordPos = posData.getBackWordPos(bestIdx)
                val backType = posData.getBackType(bestIdx)
                val length = posCursor - backWordPos
                if (length > 0) {
                    val slice = input.substring(backWordPos, posCursor).toCharArray()
                    pending.add(
                        MorphToken(
                            surfaceForm = slice,
                            offset = 0,
                            length = slice.size,
                            startOffset = backWordPos,
                            endOffset = posCursor,
                            type = backType,
                        ),
                    )
                }
                posCursor = backPos
                bestIdx = posData.getBackIndex(bestIdx)
            }

            lastBackTracePos = endPos
            positions.freeBefore(endPos)
        }
    }

    /** Segments [text] into ordered [MorphToken] entries with type and N-best `positionLength` metadata. */
    public fun analyze(text: String): List<MorphToken> {
        if (text.isEmpty()) return emptyList()
        val runner = Runner(dotFormatter = null)
        runner.resetInput(text)
        val out = ArrayList<MorphToken>()
        while (runner.pending.isNotEmpty() || !runner.end) {
            if (runner.pending.isEmpty()) {
                runner.forward()
            }
            while (runner.pending.isNotEmpty()) {
                out.add(runner.pending.removeAt(runner.pending.lastIndex))
            }
        }
        return out
    }

    /** Renders the Graphviz DOT representation of the Viterbi lattice for [text]. */
    public fun formatDot(text: String): String {
        val formatter = GraphvizFormatter<InMemoryMorphDictionary.EntryData>(connectionCosts)
        if (text.isEmpty()) return formatter.finish()
        val runner = Runner(dotFormatter = formatter)
        runner.resetInput(text)
        while (!runner.end) {
            runner.forward()
            runner.pending.clear()
        }
        return formatter.finish()
    }

    override fun tokenize(fieldName: String, text: String): List<Token> {
        val morphTokens = analyze(text)
        if (morphTokens.isEmpty()) return emptyList()
        val boundaries = HashSet<Int>()
        for (m in morphTokens) {
            boundaries.add(m.startOffset)
            boundaries.add(m.endOffset)
        }
        val sortedBounds = boundaries.toIntArray().also { it.sort() }
        val offsetToPosition = HashMap<Int, Int>(sortedBounds.size)
        for (idx in sortedBounds.indices) {
            offsetToPosition[sortedBounds[idx]] = idx
        }
        return morphTokens.map { m ->
            val pos = offsetToPosition.getValue(m.startOffset)
            val endPos = offsetToPosition.getValue(m.endOffset)
            Token(
                term = m.surfaceFormString(),
                position = pos,
                startOffset = m.startOffset,
                endOffset = m.endOffset,
                positionLength = if (initialNBestCost > 0) maxOf(1, endPos - pos) else 1,
            )
        }
    }
}
