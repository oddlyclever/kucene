package com.oddlyclever.kucene.store.index

import org.apache.lucene.index.DocIDMerger as LuceneDocIDMerger
import org.apache.lucene.index.DocsWithFieldSet as LuceneDocsWithFieldSet
import org.apache.lucene.index.FreqAndNormBuffer as LuceneFreqAndNormBuffer
import org.apache.lucene.index.MergeState as LuceneMergeState
import org.apache.lucene.index.PrefixCodedTerms as LucenePrefixCodedTerms
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.DocIdSetIterator as LuceneDocIdSetIterator
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.FixedBitSet as LuceneFixedBitSet
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LuceneCoreIndexParityTest {
    @Test
    fun testPrefixCodedTermsAndDocsWithFieldSetParity() {
        val kBuilder = PrefixCodedTerms.Builder()
        val lBuilder = LucenePrefixCodedTerms.Builder()
        val pairs = listOf("a" to "apple", "a" to "application", "a" to "apricot", "b" to "banana")
        for ((f, t) in pairs) {
            kBuilder.add(f, t.encodeToByteArray())
            lBuilder.add(LuceneTerm(f, LuceneBytesRef(t)))
        }
        val kPct = kBuilder.finish()
        val lPct = lBuilder.finish()
        kPct.setDelGen(12L)
        lPct.setDelGen(12L)
        assertEquals(lPct.size(), kPct.size())

        val kIt = kPct.iterator()
        val lIt = lPct.iterator()
        while (true) {
            val lt = lIt.next()
            val kt = kIt.next()
            if (lt == null) {
                assertNull(kt)
                break
            }
            assertEquals(lIt.field(), kIt.field())
            assertEquals(lIt.delGen(), kIt.delGen())
            assertContentEquals(lt.bytes.copyOfRange(lt.offset, lt.offset + lt.length), kt)
        }

        val kDocs = DocsWithFieldSet()
        val lDocs = LuceneDocsWithFieldSet()
        for (d in intArrayOf(0, 1, 2, 7, 15)) {
            kDocs.add(d)
            lDocs.add(d)
        }
        val kDi = kDocs.iterator()
        val lDi = lDocs.iterator()
        while (true) {
            val ld = lDi.nextDoc()
            val kd = kDi.nextDoc()
            assertEquals(ld, kd)
            if (ld == LuceneDocIdSetIterator.NO_MORE_DOCS) break
        }

        val kBuf = FreqAndNormBuffer()
        val lBuf = LuceneFreqAndNormBuffer()
        for ((f, n) in listOf(3 to 11L, 1 to 99L, 8 to 5L)) {
            kBuf.add(f, n)
            lBuf.add(f, n)
        }
        assertEquals(lBuf.size, kBuf.size)
        for (i in 0 until kBuf.size) {
            assertEquals(lBuf.freqs[i], kBuf.freqs[i])
            assertEquals(lBuf.norms[i], kBuf.norms[i])
        }
    }

    @Test
    fun testDocIDMergerSortedParityWithLucene() {
        val seg1 = intArrayOf(0, 3, 5)
        val seg2 = intArrayOf(1, 2, 4)

        class KSub(val docs: IntArray, map: MergeState.DocMap) : DocIDMerger.Sub(map) {
            var i = -1
            override fun nextDoc(): Int {
                i++
                return if (i < docs.size) docs[i] else DocIdSetIterator.NO_MORE_DOCS
            }
        }
        class LSub(val docs: IntArray, map: LuceneMergeState.DocMap) : LuceneDocIDMerger.Sub(map) {
            var i = -1
            override fun nextDoc(): Int {
                i++
                return if (i < docs.size) docs[i] else LuceneDocIdSetIterator.NO_MORE_DOCS
            }
        }

        val km = DocIDMerger.of(listOf(KSub(seg1) { it }, KSub(seg2) { it }), true)
        val lm = LuceneDocIDMerger.of(
            listOf(LSub(seg1, LuceneMergeState.DocMap { it }), LSub(seg2, LuceneMergeState.DocMap { it })),
            true,
        )
        while (true) {
            val ls = lm.next()
            val ks = km.next()
            assertEquals(ls?.mappedDocID, ks?.mappedDocID)
            if (ls == null) break
        }
    }
}
