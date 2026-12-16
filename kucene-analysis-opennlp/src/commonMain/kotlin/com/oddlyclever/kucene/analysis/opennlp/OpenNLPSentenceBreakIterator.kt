package com.oddlyclever.kucene.analysis.opennlp

import com.oddlyclever.kucene.analysis.CharArrayIterator
import com.oddlyclever.kucene.analysis.SentenceBreaker
import com.oddlyclever.kucene.analysis.opennlp.tools.NLPSentenceDetectorOp

/**
 * Pure-Kotlin sentence boundary iterator driven by [NLPSentenceDetectorOp], matching Apache
 * Lucene's `org.apache.lucene.analysis.opennlp.OpenNLPSentenceBreakIterator` and implementing
 * [SentenceBreaker] for `:kucene-analysis` segmentation pipelines.
 */
public class OpenNLPSentenceBreakIterator(
    private val sentenceOp: NLPSentenceDetectorOp,
) : SentenceBreaker {
    private var text: CharArrayIterator = CharArrayIterator()
    private var currentSentence: Int = 0
    private var sentenceStarts: IntArray = IntArray(0)

    /** Returns the current character index within the active text slice. */
    public fun current(): Int = text.getIndex()

    /** Resets to the first sentence start offset and returns it. */
    public fun first(): Int {
        currentSentence = 0
        text.setIndex(text.getBeginIndex())
        return current()
    }

    /** Moves past the final sentence to the end index (or begin index when empty) and returns it. */
    public fun last(): Int {
        if (sentenceStarts.isNotEmpty()) {
            currentSentence = sentenceStarts.size - 1
            text.setIndex(text.getEndIndex())
        } else {
            currentSentence = 0
            text.setIndex(text.getBeginIndex())
        }
        return current()
    }

    /** Advances to the next sentence start, or returns [DONE] if exhausted. */
    public fun next(): Int {
        if (text.getIndex() == text.getEndIndex() || sentenceStarts.isEmpty()) {
            return DONE
        } else if (currentSentence < sentenceStarts.size - 1) {
            text.setIndex(sentenceStarts[++currentSentence])
            return current()
        } else {
            return last()
        }
    }

    /** Steps forward or backward by [n] sentence boundaries, returning the new index or [DONE]. */
    public fun next(n: Int): Int {
        currentSentence += n
        if (n < 0) {
            if (text.getIndex() == text.getEndIndex()) {
                ++currentSentence
            }
            if (currentSentence < 0) {
                currentSentence = 0
                text.setIndex(text.getBeginIndex())
                return DONE
            }
            text.setIndex(sentenceStarts[currentSentence])
        } else if (n > 0) {
            if (currentSentence >= sentenceStarts.size) {
                currentSentence = sentenceStarts.size - 1
                text.setIndex(text.getEndIndex())
                return DONE
            }
            text.setIndex(sentenceStarts[currentSentence])
        }
        return current()
    }

    /** Moves back one sentence boundary, returning the new index or [DONE]. */
    public fun previous(): Int {
        if (text.getIndex() == text.getBeginIndex()) {
            return DONE
        }
        if (sentenceStarts.isEmpty()) {
            text.setIndex(text.getBeginIndex())
            return DONE
        }
        if (text.getIndex() == text.getEndIndex()) {
            text.setIndex(sentenceStarts[currentSentence])
        } else {
            text.setIndex(sentenceStarts[--currentSentence])
        }
        return current()
    }

    /** Returns the first sentence boundary strictly following [pos], or [DONE]. */
    public fun following(pos: Int): Int {
        if (pos < text.getBeginIndex() || pos > text.getEndIndex()) {
            throw IllegalArgumentException("offset out of bounds")
        } else if (sentenceStarts.isEmpty()) {
            text.setIndex(text.getBeginIndex())
            return DONE
        } else if (pos >= sentenceStarts[sentenceStarts.size - 1]) {
            text.setIndex(text.getEndIndex())
            currentSentence = sentenceStarts.size - 1
            return DONE
        } else {
            currentSentence = (sentenceStarts.size - 1) / 2
            moveToSentenceAt(pos, 0, sentenceStarts.size - 2)
            text.setIndex(sentenceStarts[++currentSentence])
            return current()
        }
    }

    /** Returns the sentence boundary strictly preceding [pos], or [DONE]. */
    public fun preceding(pos: Int): Int {
        if (pos < text.getBeginIndex() || pos > text.getEndIndex()) {
            throw IllegalArgumentException("offset out of bounds")
        } else if (sentenceStarts.isEmpty()) {
            text.setIndex(text.getBeginIndex())
            currentSentence = 0
            return DONE
        } else if (pos < sentenceStarts[0]) {
            text.setIndex(text.getBeginIndex())
            currentSentence = 0
            return DONE
        } else {
            currentSentence = (sentenceStarts.size - 1) / 2
            moveToSentenceAt(pos, 0, sentenceStarts.size - 1)
            return if (currentSentence == 0) {
                text.setIndex(text.getBeginIndex())
                DONE
            } else {
                text.setIndex(sentenceStarts[--currentSentence])
                current()
            }
        }
    }

    /** Configures iteration over [newText] and detects sentence boundaries. */
    public fun setText(newText: String) {
        val iter = CharArrayIterator()
        iter.setText(newText.toCharArray(), 0, newText.length)
        setText(iter)
    }

    /** Configures iteration over the slice backed by [newText] and detects sentence boundaries. */
    public fun setText(newText: CharArrayIterator) {
        text = newText
        text.setIndex(text.getBeginIndex())
        currentSentence = 0
        val fullText = iteratorToString(text)
        val spans = sentenceOp.splitSentences(fullText)
        val beginIndex = text.getBeginIndex()
        sentenceStarts = IntArray(spans.size) { i -> spans[i].start + beginIndex }
    }

    /** Returns the underlying [CharArrayIterator]. */
    public fun getText(): CharArrayIterator = text

    override fun sentenceBoundaries(text: CharArray, offset: Int, length: Int): IntArray {
        val slice = text.concatToString(offset, offset + length)
        val spans = sentenceOp.splitSentences(slice)
        if (spans.isEmpty()) return intArrayOf(offset, offset + length)
        val bounds = ArrayList<Int>(spans.size + 2)
        for (i in spans.indices) {
            val s = offset + spans[i].start
            if (bounds.isEmpty() || bounds.last() < s) {
                bounds.add(s)
            }
        }
        val endPos = offset + length
        if (bounds.isEmpty() || bounds.last() < endPos) bounds.add(endPos)
        return bounds.toIntArray()
    }

    private fun moveToSentenceAt(pos: Int, minSentence: Int, maxSentence: Int) {
        if (minSentence != maxSentence) {
            if (pos < sentenceStarts[currentSentence]) {
                val newMax = currentSentence - 1
                currentSentence = minSentence + (currentSentence - minSentence) / 2
                moveToSentenceAt(pos, minSentence, newMax)
            } else if (pos >= sentenceStarts[currentSentence + 1]) {
                val newMin = currentSentence + 1
                currentSentence = maxSentence - (maxSentence - currentSentence) / 2
                moveToSentenceAt(pos, newMin, maxSentence)
            }
        }
    }

    private fun iteratorToString(iter: CharArrayIterator): String {
        val buf = StringBuilder()
        var ch = iter.first()
        while (ch != CharArrayIterator.DONE) {
            buf.append(ch)
            ch = iter.next()
        }
        iter.setIndex(iter.getBeginIndex())
        return buf.toString()
    }

    public companion object {
        /** Sentinel boundary index matching `java.text.BreakIterator.DONE` (`-1`). */
        public const val DONE: Int = -1
    }
}
