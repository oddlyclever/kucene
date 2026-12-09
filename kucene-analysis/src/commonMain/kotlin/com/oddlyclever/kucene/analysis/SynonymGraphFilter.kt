package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.lowercaseLikeLucene

/**
 * Applies single- or multi-token synonyms from [synonyms] to a token stream, producing a graph
 * token stream with accurate [Token.position] and [Token.positionLength] values matching Apache
 * Lucene's `SynonymGraphFilter`.
 *
 * When indexing, pair this filter with [FlattenGraphFilter] so downstream inverted indexes receive
 * linear position sequences. At query time, keep the graph intact for graph-aware query parsers.
 *
 * @property synonyms Compiled [SynonymMap] of synonym rules.
 * @property ignoreCase When `true`, incoming tokens are code-point lowercased before matching
 *   against [synonyms], while preserved original tokens retain their original surface text.
 */
public class SynonymGraphFilter(
    public val synonyms: SynonymMap,
    public val ignoreCase: Boolean = false,
) : TokenFilter {

    private class BufferedOutputToken(
        val originalToken: Token?,
        val term: String,
        val startOffset: Int,
        val endOffset: Int,
        val startNode: Int,
        val endNode: Int,
    )

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty() || synonyms.isEmpty) {
            return tokens
        }

        val out = ArrayList<Token>(tokens.size)
        var lastNodeOut = -1
        var nextNodeOut = 0
        var prevInputPos = -1
        var idx = 0

        while (idx < tokens.size) {
            val match = findLongestMatch(tokens, idx)
            if (match == null) {
                val tok = tokens[idx]
                val posInc = tok.position - prevInputPos
                prevInputPos = tok.position
                lastNodeOut += posInc
                nextNodeOut = lastNodeOut + tok.positionLength
                out.add(tok.copy(position = lastNodeOut))
                idx++
            } else {
                val (entry, matchInputLength) = match
                val buffered = buildGraphTokens(tokens, idx, matchInputLength, entry, nextNodeOut)
                nextNodeOut = buffered.nextNodeOut
                prevInputPos = tokens[idx + matchInputLength - 1].position

                for (bufTok in buffered.tokens) {
                    val posInc = bufTok.startNode - lastNodeOut
                    val emittedPos = lastNodeOut + posInc
                    lastNodeOut = bufTok.startNode
                    val posLen = bufTok.endNode - bufTok.startNode
                    val base = bufTok.originalToken
                    if (base != null) {
                        out.add(
                            base.copy(
                                position = emittedPos,
                                positionLength = posLen,
                            ),
                        )
                    } else {
                        out.add(
                            Token(
                                term = bufTok.term,
                                position = emittedPos,
                                startOffset = bufTok.startOffset,
                                endOffset = bufTok.endOffset,
                                positionLength = posLen,
                            ),
                        )
                    }
                }
                idx += matchInputLength
            }
        }

        return out
    }

    private fun findLongestMatch(
        tokens: List<Token>,
        startIdx: Int,
    ): Pair<SynonymMap.Entry, Int>? {
        var node: SynonymMap.TrieNode = synonyms.root
        var bestEntry: SynonymMap.Entry? = null
        var bestLen = 0
        var i = startIdx
        while (i < tokens.size) {
            val rawTerm = tokens[i].term
            val lookupTerm = if (ignoreCase) lowercaseLikeLucene(rawTerm) else rawTerm
            val child = node.children[lookupTerm] ?: break
            node = child
            val len = i - startIdx + 1
            val entry = node.entry
            if (entry != null) {
                bestEntry = entry
                bestLen = len
            }
            i++
        }
        return if (bestEntry != null) bestEntry to bestLen else null
    }

    private class GraphBuildResult(
        val tokens: List<BufferedOutputToken>,
        val nextNodeOut: Int,
    )

    private fun buildGraphTokens(
        inputTokens: List<Token>,
        startIdx: Int,
        matchInputLength: Int,
        entry: SynonymMap.Entry,
        startNode: Int,
    ): GraphBuildResult {
        val paths = entry.outputs
        val keepOrig = entry.includeOrig
        val matchStartOffset = inputTokens[startIdx].startOffset
        val matchEndOffset = inputTokens[startIdx + matchInputLength - 1].endOffset

        var totalPathNodes = if (keepOrig) matchInputLength - 1 else 0
        for (path in paths) {
            totalPathNodes += path.size - 1
        }
        val endNode = startNode + totalPathNodes + 1
        val outputBuffer = ArrayList<BufferedOutputToken>()
        var newNodeCount = 0

        // 1. First token of each synonym side path leaving startNode
        for (path in paths) {
            val pathEndNode =
                if (path.size == 1) {
                    endNode
                } else {
                    val intermediate = startNode + newNodeCount + 1
                    newNodeCount += path.size - 1
                    intermediate
                }
            outputBuffer.add(
                BufferedOutputToken(
                    originalToken = null,
                    term = path[0],
                    startOffset = matchStartOffset,
                    endOffset = matchEndOffset,
                    startNode = startNode,
                    endNode = pathEndNode,
                ),
            )
        }

        // 2. First original token (emitted after first synonym tokens so offsets stay ordered)
        val firstOrigIdxInBuffer = outputBuffer.size
        if (keepOrig) {
            val firstOrig = inputTokens[startIdx]
            val inputEndNode =
                if (matchInputLength == 1) {
                    endNode
                } else {
                    startNode + newNodeCount + 1
                }
            outputBuffer.add(
                BufferedOutputToken(
                    originalToken = firstOrig,
                    term = firstOrig.term,
                    startOffset = firstOrig.startOffset,
                    endOffset = firstOrig.endOffset,
                    startNode = startNode,
                    endNode = inputEndNode,
                ),
            )
        }

        // 3. Remaining tokens of multi-word synonym paths
        for (pathID in paths.indices) {
            val path = paths[pathID]
            if (path.size > 1) {
                var lastNode = outputBuffer[pathID].endNode
                for (i in 1 until path.size - 1) {
                    outputBuffer.add(
                        BufferedOutputToken(
                            originalToken = null,
                            term = path[i],
                            startOffset = matchStartOffset,
                            endOffset = matchEndOffset,
                            startNode = lastNode,
                            endNode = lastNode + 1,
                        ),
                    )
                    lastNode++
                }
                outputBuffer.add(
                    BufferedOutputToken(
                        originalToken = null,
                        term = path[path.size - 1],
                        startOffset = matchStartOffset,
                        endOffset = matchEndOffset,
                        startNode = lastNode,
                        endNode = endNode,
                    ),
                )
            }
        }

        // 4. Remaining original tokens for multi-word input matches
        if (keepOrig && matchInputLength > 1) {
            var lastNode = outputBuffer[firstOrigIdxInBuffer].endNode
            for (i in 1 until matchInputLength - 1) {
                val tok = inputTokens[startIdx + i]
                outputBuffer.add(
                    BufferedOutputToken(
                        originalToken = tok,
                        term = tok.term,
                        startOffset = tok.startOffset,
                        endOffset = tok.endOffset,
                        startNode = lastNode,
                        endNode = lastNode + 1,
                    ),
                )
                lastNode++
            }
            val lastOrig = inputTokens[startIdx + matchInputLength - 1]
            outputBuffer.add(
                BufferedOutputToken(
                    originalToken = lastOrig,
                    term = lastOrig.term,
                    startOffset = lastOrig.startOffset,
                    endOffset = lastOrig.endOffset,
                    startNode = lastNode,
                    endNode = endNode,
                ),
            )
        }

        return GraphBuildResult(tokens = outputBuffer, nextNodeOut = endNode)
    }
}
