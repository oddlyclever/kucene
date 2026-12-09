package com.oddlyclever.kucene.highlighter

import org.apache.lucene.search.uhighlight.CustomSeparatorBreakIterator as LuceneCustomSeparatorBreakIterator
import org.apache.lucene.search.uhighlight.SplittingBreakIterator as LuceneSplittingBreakIterator
import org.apache.lucene.search.uhighlight.WholeBreakIterator as LuceneWholeBreakIterator
import kotlin.test.Test
import kotlin.test.assertEquals
import java.text.BreakIterator as JavaBreakIterator

class LuceneSplittingBreakIteratorParityTest {

    private fun walkAllOps(
        text: String,
        kIter: BreakIterator,
        lIter: JavaBreakIterator,
    ) {
        kIter.setText(text)
        lIter.setText(text)

        val lForward = ArrayList<Int>()
        lForward.add(lIter.first())
        while (true) {
            val nxt = lIter.next()
            if (nxt == JavaBreakIterator.DONE) break
            lForward.add(nxt)
        }

        val kForward = ArrayList<Int>()
        kForward.add(kIter.first())
        while (true) {
            val nxt = kIter.next()
            if (nxt == BreakIterator.DONE) break
            kForward.add(nxt)
        }
        assertEquals(lForward, kForward, "forward mismatch text='$text'")

        val lBackward = ArrayList<Int>()
        lBackward.add(lIter.last())
        while (true) {
            val prev = lIter.previous()
            if (prev == JavaBreakIterator.DONE) break
            lBackward.add(prev)
        }
        val kBackward = ArrayList<Int>()
        kBackward.add(kIter.last())
        while (true) {
            val prev = kIter.previous()
            if (prev == BreakIterator.DONE) break
            kBackward.add(prev)
        }
        assertEquals(lBackward, kBackward, "backward mismatch text='$text'")

        for (offset in 0..text.length) {
            assertEquals(
                lIter.following(offset),
                kIter.following(offset),
                "following($offset) mismatch text='$text'",
            )
            assertEquals(
                lIter.current(),
                kIter.current(),
                "current() after following($offset) mismatch text='$text'",
            )
        }
        for (offset in text.length downTo 0) {
            assertEquals(
                lIter.preceding(offset),
                kIter.preceding(offset),
                "preceding($offset) mismatch text='$text'",
            )
            assertEquals(
                lIter.current(),
                kIter.current(),
                "current() after preceding($offset) mismatch text='$text'",
            )
        }
    }

    @Test
    fun splittingBreakIteratorMatchesLucene106() {
        val samples = listOf(
            "",
            ":",
            "::",
            "single",
            "alpha|beta:gamma::delta|epsilon:",
            ":lead|mid:trail",
        )
        for (text in samples) {
            walkAllOps(
                text,
                SplittingBreakIterator(WholeBreakIterator(), ':'),
                LuceneSplittingBreakIterator(LuceneWholeBreakIterator(), ':'),
            )
            walkAllOps(
                text,
                SplittingBreakIterator(CustomSeparatorBreakIterator('|'), ':'),
                LuceneSplittingBreakIterator(LuceneCustomSeparatorBreakIterator('|'), ':'),
            )
        }
    }
}
