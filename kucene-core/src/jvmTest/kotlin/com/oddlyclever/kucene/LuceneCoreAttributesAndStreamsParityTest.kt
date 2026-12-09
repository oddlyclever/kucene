package com.oddlyclever.kucene

import org.apache.lucene.analysis.TokenStream as LuceneTokenStream
import org.apache.lucene.analysis.FilteringTokenFilter as LuceneFilteringTokenFilter
import org.apache.lucene.analysis.CachingTokenFilter as LuceneCachingTokenFilter
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute as LuceneCharTermAttribute
import org.apache.lucene.analysis.tokenattributes.FlagsAttribute as LuceneFlagsAttribute
import org.apache.lucene.analysis.tokenattributes.KeywordAttribute as LuceneKeywordAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute as LuceneOffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PackedTokenAttributeImpl as LucenePackedTokenAttributeImpl
import org.apache.lucene.analysis.tokenattributes.PayloadAttribute as LucenePayloadAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute as LucenePositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute as LucenePositionLengthAttribute
import org.apache.lucene.analysis.tokenattributes.SentenceAttribute as LuceneSentenceAttribute
import org.apache.lucene.analysis.tokenattributes.TermFrequencyAttribute as LuceneTermFrequencyAttribute
import org.apache.lucene.analysis.tokenattributes.TypeAttribute as LuceneTypeAttribute
import org.apache.lucene.analysis.tokenattributes.BytesTermAttributeImpl as LuceneBytesTermAttributeImpl
import org.apache.lucene.util.AttributeSource as LuceneAttributeSource
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneCoreAttributesAndStreamsParityTest {
    @Test
    fun attributeReflectionAndEndMatchesLucene() {
        val kPacked = PackedTokenAttributeImpl().apply {
            append("lucene")
            setOffset(2, 8)
            setPositionIncrement(2)
            setPositionLength(3)
            setType("<ALPHANUM>")
            setTermFrequency(4)
        }
        val lPacked = LucenePackedTokenAttributeImpl().apply {
            append("lucene")
            setOffset(2, 8)
            setPositionIncrement(2)
            setPositionLength(3)
            setType("<ALPHANUM>")
            setTermFrequency(4)
        }
        assertEquals(lPacked.reflectAsString(false), kPacked.reflectAsString(false))
        assertTrue(kPacked.getBytesRef().contentEquals(lPacked.getBytesRef().bytes.copyOf(lPacked.getBytesRef().length)))

        kPacked.end()
        lPacked.end()
        assertEquals(lPacked.reflectAsString(false), kPacked.reflectAsString(false))

        val kBytes = BytesTermAttributeImpl().apply { setBytesRef(byteArrayOf(1, 0x7f, 0x20)) }
        val lBytes = LuceneBytesTermAttributeImpl().apply { setBytesRef(LuceneBytesRef(byteArrayOf(1, 0x7f, 0x20))) }
        assertEquals(lBytes.reflectAsString(false), kBytes.reflectAsString(false))

        val kSrc = AttributeSource()
        val lSrc = LuceneAttributeSource()
        kSrc.addAttribute<FlagsAttribute>().setFlags(9)
        kSrc.addAttribute<KeywordAttribute>().setKeyword(true)
        kSrc.addAttribute<PayloadAttribute>().setPayload(byteArrayOf(10, 11))
        kSrc.addAttribute<SentenceAttribute>().setSentenceIndex(3)
        lSrc.addAttribute(LuceneFlagsAttribute::class.java).setFlags(9)
        lSrc.addAttribute(LuceneKeywordAttribute::class.java).setKeyword(true)
        lSrc.addAttribute(LucenePayloadAttribute::class.java).setPayload(LuceneBytesRef(byteArrayOf(10, 11)))
        lSrc.addAttribute(LuceneSentenceAttribute::class.java).setSentenceIndex(3)
        assertEquals(lSrc.reflectAsString(false), kSrc.reflectAsString(false))

        kSrc.endAttributes()
        lSrc.endAttributes()
        assertEquals(lSrc.reflectAsString(false), kSrc.reflectAsString(false))
    }

    @Test
    fun filteringAndCachingTokenFilterMatchLucene() {
        val tokens = listOf(
            Token("stop", position = 0, startOffset = 0, endOffset = 4),
            Token("keep1", position = 1, startOffset = 5, endOffset = 10),
            Token("stop", position = 2, startOffset = 11, endOffset = 15),
            Token("keep2", position = 3, startOffset = 16, endOffset = 21),
            Token("stop", position = 4, startOffset = 22, endOffset = 26),
        )

        val lStream = object : LuceneTokenStream() {
            private val termAtt = addAttribute(LuceneCharTermAttribute::class.java)
            private val offAtt = addAttribute(LuceneOffsetAttribute::class.java)
            private val posAtt = addAttribute(LucenePositionIncrementAttribute::class.java)
            private val lenAtt = addAttribute(LucenePositionLengthAttribute::class.java)
            private var i = 0

            override fun incrementToken(): Boolean {
                if (i >= tokens.size) return false
                clearAttributes()
                val t = tokens[i]
                termAtt.append(t.term)
                offAtt.setOffset(t.startOffset, t.endOffset)
                posAtt.setPositionIncrement(1)
                lenAtt.setPositionLength(t.positionLength)
                i++
                return true
            }

            override fun end() {
                super.end()
                offAtt.setOffset(26, 26)
            }

            override fun reset() {
                super.reset()
                i = 0
            }
        }

        val lFiltered = LuceneCachingTokenFilter(
            object : LuceneFilteringTokenFilter(lStream) {
                private val termAtt = addAttribute(LuceneCharTermAttribute::class.java)
                override fun accept(): Boolean = termAtt.toString() != "stop"
            },
        )
        val lOut = ArrayList<String>()
        lFiltered.reset()
        while (lFiltered.incrementToken()) {
            val t = lFiltered.getAttribute(LuceneCharTermAttribute::class.java).toString()
            val p = lFiltered.getAttribute(LucenePositionIncrementAttribute::class.java).getPositionIncrement()
            lOut.add("$t:$p")
        }
        lFiltered.end()
        val lEndPos = lFiltered.getAttribute(LucenePositionIncrementAttribute::class.java).getPositionIncrement()

        val kFiltered = CachingTokenFilter(
            object : FilteringTokenFilter(TokenStream.fromTokens(tokens)) {
                private val termAtt = addAttribute<CharTermAttribute>()
                override fun accept(): Boolean = termAtt.toString() != "stop"
            },
        )
        val kOut = ArrayList<String>()
        kFiltered.reset()
        while (kFiltered.incrementToken()) {
            val t = kFiltered.getAttribute<CharTermAttribute>()!!.toString()
            val p = kFiltered.getAttribute<PositionIncrementAttribute>()!!.getPositionIncrement()
            kOut.add("$t:$p")
        }
        kFiltered.end()
        val kEndPos = kFiltered.getAttribute<PositionIncrementAttribute>()!!.getPositionIncrement()

        assertEquals(lOut, kOut)
        assertEquals(lEndPos, kEndPos)
        lFiltered.close()
        kFiltered.close()
    }
}
