package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.store.RollingBuffer
import com.oddlyclever.kucene.store.automaton.Automaton

/**
 * Converts a finite acyclic [Automaton] into a sequence of graph [Token]s via topological
 * layering, matching Apache Lucene's `org.apache.lucene.analysis.AutomatonToTokenStream`.
 */
public object AutomatonToTokenStream {
    /**
     * Converts [automaton] (which must be a finite DAG rooted at state `0`) into its graph [Token]
     * list.
     *
     * @throws IllegalArgumentException if state `0` has incoming edges or a cycle exists.
     */
    public fun toTokens(automaton: Automaton): List<Token> {
        val transitions = automaton.getSortedTransitions()
        if (transitions.isEmpty()) return emptyList()

        val indegree = IntArray(transitions.size)
        for (i in transitions.indices) {
            for (t in transitions[i]) {
                indegree[t.dest] += 1
            }
        }
        if (indegree[0] != 0) {
            throw IllegalArgumentException("Start node has incoming edges, creating cycle")
        }

        val positionNodes = ArrayList<MutableList<Int>>()
        val noIncomingEdges = ArrayDeque<RemapNode>()
        val idToPos = IntArray(transitions.size)
        noIncomingEdges.addLast(RemapNode(0, 0))

        while (noIncomingEdges.isNotEmpty()) {
            val currState = noIncomingEdges.removeFirst()
            for (t in transitions[currState.id]) {
                indegree[t.dest] -= 1
                if (indegree[t.dest] == 0) {
                    noIncomingEdges.addLast(RemapNode(t.dest, currState.pos + 1))
                }
            }
            if (positionNodes.size == currState.pos) {
                positionNodes.add(mutableListOf(currState.id))
            } else {
                positionNodes[currState.pos].add(currState.id)
            }
            idToPos[currState.id] = currState.pos
        }

        for (deg in indegree) {
            if (deg != 0) {
                throw IllegalArgumentException("Cycle found in automaton")
            }
        }

        val edgesByLayer = ArrayList<List<EdgeToken>>(positionNodes.size)
        for (layer in positionNodes) {
            val edges = ArrayList<EdgeToken>()
            for (state in layer) {
                for (t in transitions[state]) {
                    for (v in t.min..t.max) {
                        val destLayer = idToPos[t.dest]
                        edges.add(EdgeToken(destLayer, v))
                        if (automaton.isAccept(t.dest) && destLayer != positionNodes.size - 1) {
                            edges.add(EdgeToken(positionNodes.size - 1, v))
                        }
                    }
                }
            }
            edgesByLayer.add(edges)
        }

        val out = ArrayList<Token>()
        var emittedPos = -1
        for (layerIdx in edgesByLayer.indices) {
            val layerEdges = edgesByLayer[layerIdx]
            for (edgeIdx in layerEdges.indices) {
                val edge = layerEdges[edgeIdx]
                val posInc = if (edgeIdx == 0) 1 else 0
                emittedPos += posInc
                out.add(
                    Token(
                        term = edge.value.toChar().toString(),
                        position = emittedPos,
                        startOffset = layerIdx,
                        endOffset = edge.destination,
                        positionLength = edge.destination - layerIdx,
                    ),
                )
            }
        }
        return out
    }

    /** Alias for [toTokens] matching Lucene's `AutomatonToTokenStream.toTokenStream` method name. */
    public fun toTokenStream(automaton: Automaton): List<Token> = toTokens(automaton)

    private class EdgeToken(val destination: Int, val value: Int)

    private class RemapNode(val id: Int, val pos: Int)
}

/**
 * Consumes a token graph (including [Token.positionLength] and position gaps) and constructs the
 * corresponding [Automaton] where transition labels are UTF-8 bytes (or Unicode code points when
 * [unicodeArcs] is `true`), inserting [POS_SEP] between adjacent tokens and [HOLE] for gaps.
 *
 * Ports Apache Lucene's `org.apache.lucene.analysis.TokenStreamToAutomaton`.
 */
public open class TokenStreamToAutomaton {
    /**
     * Whether to emit [HOLE] transitions in the automaton for missing positions (`true` by default).
     */
    public var preservePositionIncrements: Boolean = true
        private set

    /**
     * If `true`, a trailing offset gap past the last token's `endOffset` adds a trailing [HOLE].
     */
    public var finalOffsetGapAsHole: Boolean = false
        private set

    /**
     * Whether transition labels are Unicode code points instead of UTF-8 bytes (`false` by default).
     */
    public var unicodeArcs: Boolean = false
        private set

    /** Configures [preservePositionIncrements], matching Lucene's setter API. */
    public fun setPreservePositionIncrements(enablePositionIncrements: Boolean) {
        this.preservePositionIncrements = enablePositionIncrements
    }

    /** Configures [finalOffsetGapAsHole], matching Lucene's setter API. */
    public fun setFinalOffsetGapAsHole(finalOffsetGapAsHole: Boolean) {
        this.finalOffsetGapAsHole = finalOffsetGapAsHole
    }

    /** Configures [unicodeArcs], matching Lucene's setter API. */
    public fun setUnicodeArcs(unicodeArcs: Boolean) {
        this.unicodeArcs = unicodeArcs
    }

    private class Position : RollingBuffer.Resettable {
        var arriving: Int = -1
        var leaving: Int = -1

        override fun reset() {
            arriving = -1
            leaving = -1
        }
    }

    private class Positions : RollingBuffer<Position>() {
        override fun newInstance(): Position = Position()
    }

    /**
     * Subclass hook invoked on the UTF-8 bytes of each token term before adding transitions
     * (for example, to escape reserved bytes).
     */
    protected open fun changeToken(tokenBytes: ByteArray): ByteArray = tokenBytes

    /**
     * Converts [tokens] into an [Automaton], optionally accounting for trailing [endPositionIncrement]
     * and final stream [endOffset] matching Lucene's `TokenStream.end()` state.
     */
    public fun toAutomaton(
        tokens: List<Token>,
        endPositionIncrement: Int = 0,
        endOffset: Int = 0,
    ): Automaton {
        val builder = Automaton.Builder()
        builder.createState()

        val positions = Positions()
        var pos = -1
        var freedPos = 0
        var prevInputPos = -1
        var posData: Position? = null
        var maxOffset = 0

        for (token in tokens) {
            var posInc = token.position - prevInputPos
            prevInputPos = token.position
            require(posInc >= 0) { "Token positions must be non-decreasing (got $posInc)" }
            if (!preservePositionIncrements && posInc > 1) {
                posInc = 1
            }
            require(pos > -1 || posInc > 0) {
                "First token must have positive position increment (got $posInc)"
            }

            if (posInc > 0) {
                pos += posInc
                posData = positions.get(pos)
                check(posData.leaving == -1)

                if (posData.arriving == -1) {
                    if (pos == 0) {
                        posData.leaving = 0
                    } else {
                        posData.leaving = builder.createState()
                        addHoles(builder, positions, pos)
                    }
                } else {
                    posData.leaving = builder.createState()
                    builder.addTransition(posData.arriving, posData.leaving, POS_SEP)
                    if (posInc > 1) {
                        addHoles(builder, positions, pos)
                    }
                }

                while (freedPos <= pos) {
                    val freePosData = positions.get(freedPos)
                    if (freePosData.arriving == -1 || freePosData.leaving == -1) {
                        break
                    }
                    positions.freeBefore(freedPos)
                    freedPos++
                }
            }

            val endPos = pos + token.positionLength
            val termUTF8 = changeToken(token.term.encodeToByteArray())
            val endPosData = positions.get(endPos)
            if (endPosData.arriving == -1) {
                endPosData.arriving = builder.createState()
            }

            val termUnicode: IntArray?
            val termLen: Int
            if (unicodeArcs) {
                val utf16 = termUTF8.decodeToString()
                val cps = IntArray(utf16.length)
                termLen = CharacterUtils.toCodePoints(utf16.toCharArray(), 0, utf16.length, cps, 0)
                termUnicode = cps
            } else {
                termUnicode = null
                termLen = termUTF8.size
            }

            var state = posData!!.leaving
            for (idx in 0 until termLen) {
                val nextState = if (idx == termLen - 1) endPosData.arriving else builder.createState()
                val label = if (unicodeArcs) {
                    termUnicode!![idx]
                } else {
                    termUTF8[idx].toInt() and 0xFF
                }
                builder.addTransition(state, nextState, label)
                state = nextState
            }

            maxOffset = maxOf(maxOffset, token.endOffset)
        }

        var endPosInc = endPositionIncrement
        if (endPosInc == 0 && finalOffsetGapAsHole && endOffset > maxOffset) {
            endPosInc = 1
        } else if (endPosInc > 0 && !preservePositionIncrements) {
            endPosInc = 0
        }

        val endState: Int
        if (endPosInc > 0) {
            endState = builder.createState()
            var lastState = endState
            while (true) {
                val state1 = builder.createState()
                builder.addTransition(lastState, state1, HOLE)
                endPosInc--
                if (endPosInc == 0) {
                    builder.setAccept(state1, true)
                    break
                }
                val state2 = builder.createState()
                builder.addTransition(state1, state2, POS_SEP)
                lastState = state2
            }
        } else {
            endState = -1
        }

        pos++
        while (pos <= positions.getMaxPos()) {
            posData = positions.get(pos)
            if (posData.arriving != -1) {
                if (endState != -1) {
                    builder.addTransition(posData.arriving, endState, POS_SEP)
                } else {
                    builder.setAccept(posData.arriving, true)
                }
            }
            pos++
        }

        return builder.finish()
    }

    /**
     * Convenience overload tokenizing [text] with [analyzer] (using [fieldName]) and converting the
     * resulting tokens with `endOffset = text.length`.
     */
    public fun toAutomaton(analyzer: Analyzer, fieldName: String, text: String): Automaton =
        toAutomaton(analyzer.tokenize(fieldName, text), endPositionIncrement = 0, endOffset = text.length)

    public companion object {
        /** Separator arc inserted between adjacent tokens (`0x001F`). */
        public const val POS_SEP: Int = 0x001F

        /** Hole arc inserted for skipped positions (`0x001E`). */
        public const val HOLE: Int = 0x001E

        private fun addHoles(
            builder: Automaton.Builder,
            positions: RollingBuffer<Position>,
            startPos: Int,
        ) {
            var pos = startPos
            var posData = positions.get(pos)
            var prevPosData = positions.get(pos - 1)

            while (posData.arriving == -1 || prevPosData.leaving == -1) {
                if (posData.arriving == -1) {
                    posData.arriving = builder.createState()
                    builder.addTransition(posData.arriving, posData.leaving, POS_SEP)
                }
                if (prevPosData.leaving == -1) {
                    prevPosData.leaving = if (pos == 1) 0 else builder.createState()
                    if (prevPosData.arriving != -1) {
                        builder.addTransition(prevPosData.arriving, prevPosData.leaving, POS_SEP)
                    }
                }
                builder.addTransition(prevPosData.leaving, posData.arriving, HOLE)
                pos--
                if (pos <= 0) break
                posData = prevPosData
                prevPosData = positions.get(pos - 1)
            }
        }
    }
}
