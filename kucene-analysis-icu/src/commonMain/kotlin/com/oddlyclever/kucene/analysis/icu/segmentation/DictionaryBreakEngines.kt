package com.oddlyclever.kucene.analysis.icu.segmentation

import com.oddlyclever.kucene.analysis.icu.Normalizer2
import com.oddlyclever.kucene.analysis.icu.dictionary.CharacterIterator
import com.oddlyclever.kucene.analysis.icu.dictionary.DictionaryMatcher
import com.oddlyclever.kucene.analysis.icu.tokenattributes.UScript

/**
 * Bidirectional UTF-16 [CharacterIterator] over a [CharArray] slice `[begin, end)`, presenting
 * 0-based indices `[0, end - begin)` to dictionary engines and [DictionaryMatcher].
 */
internal class CharArrayCharacterIterator(
    private val text: CharArray,
    private val sliceStart: Int,
    private val sliceEnd: Int,
) : CharacterIterator {
    private val len: Int = sliceEnd - sliceStart
    private var index: Int = 0

    override fun first(): Char {
        index = 0
        return current()
    }

    override fun last(): Char {
        index = if (len > 0) len - 1 else 0
        return current()
    }

    override fun current(): Char =
        if (index in 0 until len) text[sliceStart + index] else CharacterIterator.DONE

    override fun next(): Char {
        if (index < len - 1) {
            index++
            return text[sliceStart + index]
        }
        index = len
        return CharacterIterator.DONE
    }

    override fun previous(): Char {
        if (index > 0) {
            index--
            return text[sliceStart + index]
        }
        return CharacterIterator.DONE
    }

    override fun setIndex(position: Int): Char {
        require(position in 0..len) { "Invalid index $position for length $len" }
        index = position
        return current()
    }

    override fun getBeginIndex(): Int = 0

    override fun getEndIndex(): Int = len

    override fun getIndex(): Int = index
}

internal object CharacterIteration {
    const val DONE32: Int = -1

    fun current32(iter: CharacterIterator): Int {
        val lead = iter.current()
        if (lead == CharacterIterator.DONE && iter.getIndex() >= iter.getEndIndex()) {
            return DONE32
        }
        var cp = lead.code
        if (lead.isHighSurrogate()) {
            val trail = iter.next()
            iter.previous()
            if (trail.isLowSurrogate()) {
                cp = ((lead.code - 0xD800) shl 10) + (trail.code - 0xDC00) + 0x10000
            }
        }
        return cp
    }

    fun next32(iter: CharacterIterator): Int {
        val c1 = iter.current()
        if (c1 == CharacterIterator.DONE && iter.getIndex() >= iter.getEndIndex()) {
            return DONE32
        }
        var c2 = iter.next()
        if (c1.isHighSurrogate() && iter.getIndex() < iter.getEndIndex() && c2.isLowSurrogate()) {
            c2 = iter.next()
        }
        if (c2 == CharacterIterator.DONE && iter.getIndex() >= iter.getEndIndex()) {
            return DONE32
        }
        return current32(iter)
    }

    fun previous32(iter: CharacterIterator): Int {
        if (iter.getIndex() <= iter.getBeginIndex()) return DONE32
        val c1 = iter.previous()
        if (c1.isLowSurrogate() && iter.getIndex() > iter.getBeginIndex()) {
            val c0 = iter.previous()
            if (c0.isHighSurrogate()) {
                return ((c0.code - 0xD800) shl 10) + (c1.code - 0xDC00) + 0x10000
            }
            iter.next()
        }
        return c1.code
    }
}

internal interface LanguageBreakEngine {
    fun handles(c: Int): Boolean

    fun findBreaks(
        text: CharacterIterator,
        startPos: Int,
        endPos: Int,
        foundBreaks: DictionaryBreakEngine.DequeI,
    ): Int
}

internal abstract class DictionaryBreakEngine {
    class PossibleWord {
        private val lengths = IntArray(POSSIBLE_WORD_LIST_MAX)
        private val count = IntArray(1)
        private var prefix: Int = 0
        private var offset: Int = -1
        private var mark: Int = 0
        private var current: Int = 0

        fun candidates(fIter: CharacterIterator, dict: DictionaryMatcher, rangeEnd: Int): Int {
            val start = fIter.getIndex()
            if (start != offset) {
                offset = start
                prefix = dict.matches(fIter, rangeEnd - start, lengths, count, lengths.size)
                if (count[0] <= 0) {
                    fIter.setIndex(start)
                }
            }
            if (count[0] > 0) {
                fIter.setIndex(start + lengths[count[0] - 1])
            }
            current = count[0] - 1
            mark = current
            return count[0]
        }

        fun acceptMarked(fIter: CharacterIterator): Int {
            fIter.setIndex(offset + lengths[mark])
            return lengths[mark]
        }

        fun backUp(fIter: CharacterIterator): Boolean {
            if (current > 0) {
                fIter.setIndex(offset + lengths[--current])
                return true
            }
            return false
        }

        fun longestPrefix(): Int = prefix

        fun markCurrent() {
            mark = current
        }

        private companion object {
            const val POSSIBLE_WORD_LIST_MAX = 20
        }
    }

    class DequeI {
        private var data = IntArray(50)
        private var lastIdx: Int = 4
        private var firstIdx: Int = 4

        val size: Int get() = firstIdx - lastIdx

        fun isEmpty(): Boolean = size == 0

        private fun grow() {
            val next = IntArray(data.size * 2)
            data.copyInto(next, destinationOffset = 0, startIndex = 0, endIndex = data.size)
            data = next
        }

        fun offer(v: Int) {
            check(lastIdx > 0)
            data[--lastIdx] = v
        }

        fun push(v: Int) {
            if (firstIdx >= data.size) grow()
            data[firstIdx++] = v
        }

        fun pop(): Int {
            check(size > 0)
            return data[--firstIdx]
        }

        fun peek(): Int {
            check(size > 0)
            return data[firstIdx - 1]
        }

        fun elementAt(i: Int): Int {
            check(i < size)
            return data[lastIdx + i]
        }

        fun removeAllElements() {
            lastIdx = 4
            firstIdx = 4
        }
    }

    protected abstract fun containsChar(c: Int): Boolean

    fun findBreaks(
        text: CharacterIterator,
        startPos: Int,
        endPos: Int,
        foundBreaks: DequeI,
    ): Int {
        val start = text.getIndex()
        var current: Int
        var c = CharacterIteration.current32(text)
        while (true) {
            current = text.getIndex()
            if (current >= endPos || c == CharacterIteration.DONE32 || !containsChar(c)) break
            CharacterIteration.next32(text)
            c = CharacterIteration.current32(text)
        }
        val rangeEnd = current
        val result = divideUpDictionaryRange(text, start, rangeEnd, foundBreaks)
        text.setIndex(rangeEnd)
        return result
    }

    protected abstract fun divideUpDictionaryRange(
        text: CharacterIterator,
        rangeStart: Int,
        rangeEnd: Int,
        foundBreaks: DequeI,
    ): Int
}

/**
 * Shared Southeast Asian dictionary segmentation loop matching ICU4J 77.1's `ThaiBreakEngine`,
 * `LaoBreakEngine`, `KhmerBreakEngine`, and `BurmeseBreakEngine`.
 */
internal abstract class SoutheastAsianBreakEngine(
    private val script: Int,
    private val dictionary: DictionaryMatcher,
    private val minWordSpan: Int,
    private val handleThaiSuffixes: Boolean = false,
) : DictionaryBreakEngine(), LanguageBreakEngine {
    override fun handles(c: Int): Boolean = SegmentationData.getScript(c) == script

    override fun containsChar(c: Int): Boolean =
        SegmentationData.getScript(c) == script && SegmentationData.isComplexContext(c)

    protected abstract fun isBeginWord(c: Int): Boolean

    protected abstract fun isEndWord(c: Int): Boolean

    private fun isMark(c: Int): Boolean =
        c == 0x0020 || (containsChar(c) && SegmentationData.isCombiningMark(c))

    override fun divideUpDictionaryRange(
        text: CharacterIterator,
        rangeStart: Int,
        rangeEnd: Int,
        foundBreaks: DequeI,
    ): Int {
        if ((rangeEnd - rangeStart) < minWordSpan) {
            return 0
        }
        var wordsFound = 0
        val words = Array(LOOKAHEAD) { PossibleWord() }
        text.setIndex(rangeStart)
        var current: Int
        while (true) {
            current = text.getIndex()
            if (current >= rangeEnd) break
            var wordLength = 0
            val candidates = words[wordsFound % LOOKAHEAD].candidates(text, dictionary, rangeEnd)
            if (candidates == 1) {
                wordLength = words[wordsFound % LOOKAHEAD].acceptMarked(text)
                wordsFound += 1
            } else if (candidates > 1) {
                var foundBest = false
                if (text.getIndex() < rangeEnd) {
                    do {
                        if (words[(wordsFound + 1) % LOOKAHEAD].candidates(text, dictionary, rangeEnd) > 0) {
                            words[wordsFound % LOOKAHEAD].markCurrent()
                            if (text.getIndex() >= rangeEnd) {
                                break
                            }
                            do {
                                if (words[(wordsFound + 2) % LOOKAHEAD].candidates(text, dictionary, rangeEnd) > 0) {
                                    words[wordsFound % LOOKAHEAD].markCurrent()
                                    foundBest = true
                                    break
                                }
                            } while (words[(wordsFound + 1) % LOOKAHEAD].backUp(text))
                        }
                    } while (words[wordsFound % LOOKAHEAD].backUp(text) && !foundBest)
                }
                wordLength = words[wordsFound % LOOKAHEAD].acceptMarked(text)
                wordsFound += 1
            }

            if (text.getIndex() < rangeEnd && wordLength < ROOT_COMBINE_THRESHOLD) {
                if (words[wordsFound % LOOKAHEAD].candidates(text, dictionary, rangeEnd) <= 0 &&
                    (wordLength == 0 || words[wordsFound % LOOKAHEAD].longestPrefix() < PREFIX_COMBINE_THRESHOLD)
                ) {
                    var remaining = rangeEnd - (current + wordLength)
                    var pc = text.current().code
                    var chars = 0
                    while (true) {
                        text.next()
                        val uc = text.current().code
                        chars += 1
                        if (--remaining <= 0) break
                        if (isEndWord(pc) && isBeginWord(uc)) {
                            val candidate = words[(wordsFound + 1) % LOOKAHEAD].candidates(text, dictionary, rangeEnd)
                            text.setIndex(current + wordLength + chars)
                            if (candidate > 0) break
                        }
                        pc = uc
                    }
                    if (wordLength <= 0) {
                        wordsFound += 1
                    }
                    wordLength += chars
                } else {
                    text.setIndex(current + wordLength)
                }
            }

            while (true) {
                val currPos = text.getIndex()
                if (currPos >= rangeEnd || !isMark(text.current().code)) break
                text.next()
                wordLength += text.getIndex() - currPos
            }

            if (handleThaiSuffixes && text.getIndex() < rangeEnd && wordLength > 0) {
                var uc = text.current().code
                if (words[wordsFound % LOOKAHEAD].candidates(text, dictionary, rangeEnd) <= 0 &&
                    (uc == THAI_PAIYANNOI || uc == THAI_MAIYAMOK)
                ) {
                    if (uc == THAI_PAIYANNOI) {
                        val prevChar = text.previous().code
                        if (prevChar != THAI_PAIYANNOI && prevChar != THAI_MAIYAMOK) {
                            text.next()
                            text.next()
                            wordLength += 1
                            uc = text.current().code
                        } else {
                            text.next()
                        }
                    }
                    if (uc == THAI_MAIYAMOK) {
                        if (text.previous().code != THAI_MAIYAMOK) {
                            text.next()
                            text.next()
                            wordLength += 1
                        } else {
                            text.next()
                        }
                    }
                } else {
                    text.setIndex(current + wordLength)
                }
            }

            if (wordLength > 0) {
                foundBreaks.push(current + wordLength)
            }
        }

        if (!foundBreaks.isEmpty() && foundBreaks.peek() >= rangeEnd) {
            foundBreaks.pop()
            wordsFound -= 1
        }
        return wordsFound
    }

    private companion object {
        const val LOOKAHEAD = 3
        const val ROOT_COMBINE_THRESHOLD = 3
        const val PREFIX_COMBINE_THRESHOLD = 3
        const val THAI_PAIYANNOI = 0x0E2F
        const val THAI_MAIYAMOK = 0x0E46
    }
}

internal class ThaiBreakEngine(dictionary: DictionaryMatcher) :
    SoutheastAsianBreakEngine(UScript.THAI, dictionary, minWordSpan = 4, handleThaiSuffixes = true) {
    override fun isBeginWord(c: Int): Boolean = c in 0x0E01..0x0E2E || c in 0x0E40..0x0E44
    override fun isEndWord(c: Int): Boolean = containsChar(c) && c != 0x0E31 && c !in 0x0E40..0x0E44
}

internal class LaoBreakEngine(dictionary: DictionaryMatcher) :
    SoutheastAsianBreakEngine(UScript.LAO, dictionary, minWordSpan = 2) {
    override fun isBeginWord(c: Int): Boolean =
        c in 0x0E81..0x0EAE || c in 0x0EC0..0x0EC4 || c == 0x0EDC || c == 0x0EDD
    override fun isEndWord(c: Int): Boolean = containsChar(c) && c !in 0x0EC0..0x0EC4
}

internal class KhmerBreakEngine(dictionary: DictionaryMatcher) :
    SoutheastAsianBreakEngine(UScript.KHMER, dictionary, minWordSpan = 4) {
    override fun isBeginWord(c: Int): Boolean = c in 0x1780..0x17B3
    override fun isEndWord(c: Int): Boolean = containsChar(c) && c != 0x17D2
}

internal class BurmeseBreakEngine(dictionary: DictionaryMatcher) :
    SoutheastAsianBreakEngine(UScript.MYANMAR, dictionary, minWordSpan = 2) {
    override fun isBeginWord(c: Int): Boolean = c in 0x1000..0x102A
    override fun isEndWord(c: Int): Boolean = containsChar(c)
}

/**
 * Pure-Kotlin port of ICU4J 77.1 `CjkBreakEngine` (`korean = false`, `isPhraseBreaking = false`),
 * using NFKC normalization via [Normalizer2.NFKC] and dynamic programming word cost minimization.
 */
internal class CjkBreakEngine(
    private val dictionary: DictionaryMatcher,
) : DictionaryBreakEngine(), LanguageBreakEngine {
    override fun handles(c: Int): Boolean = containsChar(c)

    override fun containsChar(c: Int): Boolean {
        val sc = SegmentationData.getScript(c)
        return sc == UScript.HAN ||
            sc == UScript.HIRAGANA ||
            sc == UScript.KATAKANA ||
            c == 0x30FC ||
            c == 0xFF70 ||
            c == 0xFF9E ||
            c == 0xFF9F
    }

    override fun divideUpDictionaryRange(
        text: CharacterIterator,
        rangeStart: Int,
        rangeEnd: Int,
        foundBreaks: DequeI,
    ): Int {
        if (rangeStart >= rangeEnd) return 0
        text.setIndex(rangeStart)
        val sb = StringBuilder(rangeEnd - rangeStart)
        while (text.getIndex() < rangeEnd) {
            sb.append(text.current())
            text.next()
        }
        val prenormstr = sb.toString()

        val nfkc = Normalizer2.NFKC
        val normText: CharacterIterator
        val numCodePts: Int
        val charPositions: IntArray

        if (nfkc.isNormalized(prenormstr)) {
            normText = CharArrayCharacterIterator(prenormstr.toCharArray(), 0, prenormstr.length)
            val positions = IntArray(prenormstr.length + 1)
            positions[0] = 0
            var idx = 0
            var pts = 0
            while (idx < prenormstr.length) {
                val cp = Normalizer2.codePointAt(prenormstr, idx)
                idx += Normalizer2.charCount(cp)
                pts++
                positions[pts] = idx
            }
            numCodePts = pts
            charPositions = positions
        } else {
            // Segment at NFKC boundary-before starters to reproduce ICU Normalizer.getIndex() positions
            val normBuf = StringBuilder(prenormstr.length + 8)
            val posList = ArrayList<Int>(prenormstr.length + 1)
            posList.add(0)
            var segStart = 0
            val n = prenormstr.length
            while (segStart < n) {
                val firstCp = Normalizer2.codePointAt(prenormstr, segStart)
                var segEnd = segStart + Normalizer2.charCount(firstCp)
                while (segEnd < n) {
                    val cp = Normalizer2.codePointAt(prenormstr, segEnd)
                    if (nfkc.hasBoundaryBefore(cp)) break
                    segEnd += Normalizer2.charCount(cp)
                }
                val segNorm = nfkc.normalize(prenormstr.substring(segStart, segEnd))
                normBuf.append(segNorm)
                var j = 0
                while (j < segNorm.length) {
                    val outCp = Normalizer2.codePointAt(segNorm, j)
                    j += Normalizer2.charCount(outCp)
                    posList.add(if (j < segNorm.length) segStart else segEnd)
                }
                segStart = segEnd
            }
            val normStr = normBuf.toString()
            normText = CharArrayCharacterIterator(normStr.toCharArray(), 0, normStr.length)
            numCodePts = posList.size - 1
            charPositions = IntArray(posList.size) { posList[it] }
        }

        val bestSnlp = IntArray(numCodePts + 1) { Int.MAX_VALUE }
        bestSnlp[0] = 0
        val prev = IntArray(numCodePts + 1) { -1 }

        val values = IntArray(numCodePts)
        val lengths = IntArray(numCodePts)
        val countArr = IntArray(1)

        var ix = 0
        normText.setIndex(0)
        var isPrevKatakana = false
        for (i in 0 until numCodePts) {
            normText.setIndex(ix)
            if (bestSnlp[i] != Int.MAX_VALUE) {
                val maxSearchLength = minOf(MAX_WORD_SIZE, numCodePts - i)
                dictionary.matches(normText, maxSearchLength, lengths, countArr, maxSearchLength, values)
                var count = countArr[0]
                normText.setIndex(ix)
                val curCp = CharacterIteration.current32(normText)
                if ((count == 0 || lengths[0] != 1) && curCp != CharacterIteration.DONE32) {
                    values[count] = MAX_SNLP
                    lengths[count] = 1
                    count++
                }
                for (j in 0 until count) {
                    val newSnlp = bestSnlp[i] + values[j]
                    val target = lengths[j] + i
                    if (newSnlp < bestSnlp[target]) {
                        bestSnlp[target] = newSnlp
                        prev[target] = i
                    }
                }
                val isKatakana = isKatakana(curCp)
                if (!isPrevKatakana && isKatakana) {
                    var j = i + 1
                    CharacterIteration.next32(normText)
                    while (j < numCodePts && (j - i) < MAX_KATAKANA_GROUP_LENGTH &&
                        isKatakana(CharacterIteration.current32(normText))
                    ) {
                        CharacterIteration.next32(normText)
                        j++
                    }
                    if ((j - i) < MAX_KATAKANA_GROUP_LENGTH) {
                        val newSnlp = bestSnlp[i] + getKatakanaCost(j - i)
                        if (newSnlp < bestSnlp[j]) {
                            bestSnlp[j] = newSnlp
                            prev[j] = i
                        }
                    }
                }
                isPrevKatakana = isKatakana
            }
            normText.setIndex(ix)
            CharacterIteration.next32(normText)
            ix = normText.getIndex()
        }

        val tBoundary = IntArray(numCodePts + 1)
        var numBreaks = 0
        if (bestSnlp[numCodePts] == Int.MAX_VALUE) {
            tBoundary[numBreaks++] = numCodePts
        } else {
            var i = numCodePts
            while (i > 0) {
                tBoundary[numBreaks++] = i
                i = prev[i]
            }
        }

        if (foundBreaks.isEmpty() || foundBreaks.peek() < rangeStart) {
            tBoundary[numBreaks++] = 0
        }

        var correctedNumBreaks = 0
        var previous = -1
        for (i in numBreaks - 1 downTo 0) {
            val pos = charPositions[tBoundary[i]] + rangeStart
            if (pos > previous && pos != rangeStart) {
                foundBreaks.push(pos)
                correctedNumBreaks++
            }
            previous = pos
        }

        if (!foundBreaks.isEmpty() && foundBreaks.peek() == rangeEnd) {
            foundBreaks.pop()
            correctedNumBreaks--
        }
        if (!foundBreaks.isEmpty()) {
            text.setIndex(foundBreaks.peek())
        }
        return correctedNumBreaks
    }

    private companion object {
        const val MAX_WORD_SIZE = 20
        const val MAX_KATAKANA_LENGTH = 8
        const val MAX_KATAKANA_GROUP_LENGTH = 20
        const val MAX_SNLP = 255
        val KATAKANA_COST = intArrayOf(8192, 984, 408, 240, 204, 252, 300, 372, 480)

        fun getKatakanaCost(wordLength: Int): Int =
            if (wordLength > MAX_KATAKANA_LENGTH) 8192 else KATAKANA_COST[wordLength]

        fun isKatakana(value: Int): Boolean =
            (value in 0x30A1..0x30FE && value != 0x30FB) || (value in 0xFF66..0xFF9F)
    }
}
