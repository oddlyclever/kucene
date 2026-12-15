package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Converts a graph [Token] stream (such as the output of [SynonymGraphFilter]) into a flattened
 * form whose nodes form a linear chain with no side paths, suitable for inverted-index ingestion.
 *
 * Mirrors Apache Lucene's `FlattenGraphFilter`: preserves token offsets without backward jumps
 * and updates [Token.position] and [Token.positionLength] identically to Lucene 10.6.
 */
public class FlattenGraphFilter : TokenFilter {
    private var maxLookaheadUsed: Int = 0

    /** Returns the maximum number of buffered lookahead nodes seen in the most recent [filter] run. */
    public fun getMaxLookaheadUsed(): Int = maxLookaheadUsed

    private class InputNode(val node: Int) {
        val tokens: ArrayList<Token> = ArrayList()
        var maxToNode: Int = -1
        var minToNode: Int = Int.MAX_VALUE
        var outputNode: Int = -1
        var nextOut: Int = 0
    }

    private class OutputNode(val node: Int) {
        val inputNodes: ArrayList<Int> = ArrayList()
        var nextOut: Int = 0
        var startOffset: Int = -1
        var endOffset: Int = -1
    }

    override fun filter(tokens: List<Token>): List<Token> {
        maxLookaheadUsed = 0
        if (tokens.isEmpty()) {
            return emptyList()
        }

        val inputNodes = HashMap<Int, InputNode>()
        val outputNodes = HashMap<Int, OutputNode>()
        var maxInputPos = 0
        var maxOutputPos = 0

        fun getInputNode(idx: Int): InputNode {
            if (idx > maxInputPos) maxInputPos = idx
            return inputNodes.getOrPut(idx) { InputNode(-1) }
        }

        fun getOutputNode(idx: Int): OutputNode {
            if (idx > maxOutputPos) maxOutputPos = idx
            return outputNodes.getOrPut(idx) { OutputNode(-1) }
        }

        val in0 = InputNode(0)
        in0.outputNode = 0
        inputNodes[0] = in0
        maxLookaheadUsed = maxOf(maxLookaheadUsed, inputNodes.size)

        val out0 = OutputNode(0)
        out0.inputNodes.add(0)
        out0.startOffset = 0
        outputNodes[0] = out0

        var inputFrom = -1
        var outputFrom = 0
        var lastOutputFrom = -1
        var lastStartOffset = 0
        var prevInputPos = -1
        val result = ArrayList<Token>(tokens.size)

        fun freeBefore(output: OutputNode, freeBeforeIdx: Int) {
            outputFrom++
            for (k in inputNodes.keys.toList()) {
                if (k < freeBeforeIdx) inputNodes.remove(k)
            }
            for (k in outputNodes.keys.toList()) {
                if (k < outputFrom) outputNodes.remove(k)
            }
        }

        fun recoverFromHole(
            src: InputNode,
            startOffset: Int,
            posInc: Int,
        ): OutputNode {
            // Recreate src node reference if newly allocated at inputFrom.
            val newSrc = InputNode(inputFrom)
            inputNodes[inputFrom] = newSrc

            val previousInputFrom = inputFrom - posInc
            val outIndex =
                if (previousInputFrom >= 0) {
                    val offsetSrc = getInputNode(previousInputFrom)
                    if (offsetSrc.minToNode < inputFrom) {
                        getInputNode(offsetSrc.minToNode).outputNode + 1
                    } else {
                        maxOutputPos
                    }
                } else {
                    maxOutputPos + 1
                }

            val outSrc = getOutputNode(outIndex)
            newSrc.outputNode = outIndex
            if (outSrc.node == -1) {
                val created = OutputNode(outIndex)
                created.startOffset = startOffset
                created.inputNodes.add(inputFrom)
                outputNodes[outIndex] = created
                return created
            } else {
                outSrc.startOffset = maxOf(startOffset, outSrc.startOffset)
                outSrc.inputNodes.add(inputFrom)
                return outSrc
            }
        }

        fun drainFrozen(done: Boolean) {
            while (outputFrom < maxOutputPos) {
                val output = getOutputNode(outputFrom)
                if (output.inputNodes.isEmpty()) {
                    outputFrom++
                    continue
                }

                var maxToNode = -1
                for (inputNodeId in output.inputNodes) {
                    val inNode = getInputNode(inputNodeId)
                    maxToNode = maxOf(maxToNode, inNode.maxToNode)
                }

                if (maxToNode <= inputFrom || done) {
                    val inNodeId = output.inputNodes[output.nextOut]
                    val inNode = getInputNode(inNodeId)
                    if (done && inNode.tokens.isEmpty() && outputFrom >= maxOutputPos) {
                        break
                    }
                    if (inNode.tokens.isEmpty()) {
                        if (output.inputNodes.size > 1) {
                            output.nextOut++
                            if (output.nextOut < output.inputNodes.size) {
                                continue
                            }
                        }
                        val minIn = output.inputNodes.min()
                        freeBefore(output, minIn)
                        continue
                    }

                    val tok = inNode.tokens[inNode.nextOut]
                    val posInc = outputFrom - lastOutputFrom
                    val emittedPos = lastOutputFrom + posInc
                    val toInputNodeId = inNode.node + tok.positionLength
                    val toInputNode = getInputNode(toInputNodeId)
                    val emittedPosLen = toInputNode.outputNode - outputFrom
                    lastOutputFrom = outputFrom
                    inNode.nextOut++

                    val outputEndNode = getOutputNode(toInputNode.outputNode)
                    val startOffset = maxOf(lastStartOffset, output.startOffset)
                    val endOffset = maxOf(startOffset, outputEndNode.endOffset)
                    lastStartOffset = startOffset

                    result.add(
                        tok.copy(
                            position = emittedPos,
                            startOffset = startOffset,
                            endOffset = endOffset,
                            positionLength = emittedPosLen,
                        ),
                    )

                    if (inNode.nextOut == inNode.tokens.size) {
                        output.nextOut++
                        if (output.nextOut == output.inputNodes.size) {
                            val minIn = output.inputNodes.min()
                            freeBefore(output, minIn)
                        }
                    }
                } else {
                    break
                }
            }
        }

        for (tok in tokens) {
            drainFrozen(done = false)

            val positionIncrement = tok.position - prevInputPos
            prevInputPos = tok.position
            inputFrom += positionIncrement

            val startOffset = tok.startOffset
            val endOffset = tok.endOffset
            val inputTo = inputFrom + tok.positionLength

            var src = getInputNode(inputFrom)
            if (src.node == -1) {
                recoverFromHole(src, startOffset, positionIncrement)
                src = getInputNode(inputFrom)
            } else {
                var outSrc = getOutputNode(src.outputNode)
                if (positionIncrement > 1 &&
                    src.outputNode - getInputNode(inputFrom - positionIncrement).outputNode <= 1 &&
                    getInputNode(inputFrom - positionIncrement).minToNode != inputFrom
                ) {
                    outSrc.inputNodes.remove(inputFrom)
                    src.outputNode = -1
                    val prevEndOffset = outSrc.endOffset
                    outSrc = recoverFromHole(src, startOffset, positionIncrement)
                    src = getInputNode(inputFrom)
                    outSrc.endOffset = prevEndOffset
                }
                if (outSrc.startOffset == -1 || startOffset > outSrc.startOffset) {
                    outSrc.startOffset = maxOf(startOffset, outSrc.startOffset)
                }
            }

            src.tokens.add(tok)
            src.maxToNode = maxOf(src.maxToNode, inputTo)
            src.minToNode = minOf(src.minToNode, inputTo)

            var dest = getInputNode(inputTo)
            if (dest.node == -1) {
                val createdDest = InputNode(inputTo)
                inputNodes[inputTo] = createdDest
                dest = createdDest
            }

            val outputEndNodeIdx = src.outputNode + 1
            if (outputEndNodeIdx > dest.outputNode) {
                if (dest.outputNode != -1) {
                    getOutputNode(dest.outputNode).inputNodes.remove(inputTo)
                }
                var targetOut = outputNodes[outputEndNodeIdx]
                if (targetOut == null) {
                    targetOut = OutputNode(outputEndNodeIdx)
                    outputNodes[outputEndNodeIdx] = targetOut
                } else if (targetOut.node == -1) {
                    val createdOut = OutputNode(outputEndNodeIdx)
                    createdOut.startOffset = targetOut.startOffset
                    createdOut.endOffset = targetOut.endOffset
                    createdOut.inputNodes.addAll(targetOut.inputNodes)
                    outputNodes[outputEndNodeIdx] = createdOut
                    targetOut = createdOut
                }
                if (outputEndNodeIdx > maxOutputPos) {
                    maxOutputPos = outputEndNodeIdx
                }
                targetOut.inputNodes.add(inputTo)
                dest.outputNode = outputEndNodeIdx
            }

            val outDest = getOutputNode(dest.outputNode)
            if (outDest.endOffset == -1 || endOffset < outDest.endOffset) {
                outDest.endOffset = endOffset
            }
            if (inputNodes.size > maxLookaheadUsed) {
                maxLookaheadUsed = inputNodes.size
            }
        }

        drainFrozen(done = true)
        return result
    }
}
