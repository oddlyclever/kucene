package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.TextField
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/** `IndexWriterConfig.setSimilarity` decides the norms written at index time, as in Lucene 10.6. */
class LuceneIndexTimeSimilarityParityTest {
    /** Tokens as (term, positionIncrement). */
    private class Tokens(private val tokens: List<Pair<String, Int>>) : TokenStream() {
        private val term = addAttribute(CharTermAttribute::class.java)
        private val posInc = addAttribute(PositionIncrementAttribute::class.java)
        private var i = 0
        override fun incrementToken(): Boolean {
            if (i >= tokens.size) return false
            clearAttributes()
            term.append(tokens[i].first)
            posInc.positionIncrement = tokens[i].second
            i++
            return true
        }
        override fun reset() {
            super.reset()
            i = 0
        }
    }

    private val docs = listOf(
        listOf("fast" to 1, "quick" to 0, "fox" to 1),
        listOf("a" to 1, "b" to 1, "c" to 1, "d" to 1, "dd" to 0, "ddd" to 0),
        listOf("solo" to 1),
    )

    private fun kucenePositions(tokens: List<Pair<String, Int>>): List<TokenOccurrence> {
        var pos = -1
        return tokens.map { (t, inc) -> pos += inc; TokenOccurrence(t.encodeToByteArray(), pos) }
    }

    private fun norms(dir: org.apache.lucene.store.Directory): List<Long> = org.apache.lucene.index.DirectoryReader.open(dir).use { r ->
        r.leaves().flatMap { leaf ->
            val n = leaf.reader().getNormValues("body")!!
            (0 until leaf.reader().maxDoc()).map { if (n.advanceExact(it)) n.longValue() else -1L }
        }
    }

    private fun copy(k: ByteArrayDirectory) = ByteBuffersDirectory().also { l ->
        for (name in k.listAll()) {
            if (name == "write.lock") continue
            val bytes = k.openInput(name).use { ByteArray(it.length.toInt()).also { b -> it.readBytes(b, 0, b.size) } }
            l.createOutput(name, org.apache.lucene.store.IOContext.DEFAULT).use { it.writeBytes(bytes, bytes.size) }
        }
    }

    private fun compare(lSim: org.apache.lucene.search.similarities.Similarity, kSim: com.oddlyclever.kucene.Similarity) {
        val l = ByteBuffersDirectory()
        org.apache.lucene.index.IndexWriter(l, org.apache.lucene.index.IndexWriterConfig().setSimilarity(lSim)).use { w ->
            for (d in docs) w.addDocument(Document().apply { add(TextField("body", Tokens(d))) })
        }
        val k = ByteArrayDirectory()
        IndexWriter(k, IndexWriterConfig().setSimilarity(kSim)).use { w ->
            for (d in docs) w.addDocument(Lucene10Document(listOf(IndexableField.Indexed("body", kucenePositions(d)))))
            w.commit()
        }
        assertEquals(norms(l), norms(copy(k)), "$kSim")
    }

    @Test
    fun normsFollowTheConfiguredSimilarity() {
        compare(org.apache.lucene.search.similarities.BM25Similarity(), com.oddlyclever.kucene.BM25Similarity())
        compare(org.apache.lucene.search.similarities.BM25Similarity(1.2f, 0.75f, false), com.oddlyclever.kucene.BM25Similarity(discountOverlaps = false))
        compare(
            object : org.apache.lucene.search.similarities.Similarity() {
                override fun computeNorm(state: org.apache.lucene.index.FieldInvertState): Long = state.length * 10L + 3
                override fun scorer(boost: Float, c: org.apache.lucene.search.CollectionStatistics, vararg t: org.apache.lucene.search.TermStatistics) =
                    object : SimScorer() { override fun score(freq: Float, norm: Long): Float = 1f }
            },
            object : com.oddlyclever.kucene.Similarity() {
                override fun computeNorm(state: com.oddlyclever.kucene.FieldInvertState): Long = state.getLength() * 10L + 3
                override fun scorer(boost: Float, collection: com.oddlyclever.kucene.CollectionStatistics, terms: List<com.oddlyclever.kucene.TermStatistics>) =
                    com.oddlyclever.kucene.SimScorer { _, _ -> 1f }
                override fun toString(): String = "custom"
            },
        )
    }
}
