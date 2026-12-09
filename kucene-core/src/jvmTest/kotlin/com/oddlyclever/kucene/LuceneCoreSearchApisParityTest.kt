package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesSkipper
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.IntPoint as LuceneIntPoint
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader as LuceneDirectoryReader
import org.apache.lucene.index.DocValuesSkipper as LuceneDocValuesSkipper
import org.apache.lucene.index.IndexWriter as LuceneIndexWriter
import org.apache.lucene.index.IndexWriterConfig as LuceneIndexWriterConfig
import org.apache.lucene.index.MultiTerms as LuceneMultiTerms
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.BoostAttributeImpl as LuceneBoostAttributeImpl
import org.apache.lucene.search.ConstantScoreScorer as LuceneConstantScoreScorer
import org.apache.lucene.search.DocAndFloatFeatureBuffer as LuceneDocAndFloatFeatureBuffer
import org.apache.lucene.search.DocAndScoreAccBuffer as LuceneDocAndScoreAccBuffer
import org.apache.lucene.search.DocIdSetIterator as LuceneDocIdSetIterator
import org.apache.lucene.search.FuzzyTermsEnum as LuceneFuzzyTermsEnum
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MaxNonCompetitiveBoostAttributeImpl as LuceneMaxNonCompetitiveBoostAttributeImpl
import org.apache.lucene.search.Multiset as LuceneMultiset
import org.apache.lucene.search.ScoreMode as LuceneScoreMode
import org.apache.lucene.search.SkipBlockRangeIterator as LuceneSkipBlockRangeIterator
import org.apache.lucene.store.ByteBuffersDirectory as LuceneByteBuffersDirectory
import org.apache.lucene.util.Bits as LuceneBits
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneCoreSearchApisParityTest {
    @Test
    fun multisetAndBoostAttributesMatchLucene() {
        val kSet = Multiset<String>()
        val lSet = LuceneMultiset<String>()
        for (item in listOf("alpha", "alpha", "beta", "gamma")) {
            kSet.add(item)
            lSet.add(item)
        }
        assertEquals(lSet.size, kSet.size)
        assertEquals(lSet.remove("alpha"), kSet.remove("alpha"))
        assertEquals(lSet.remove("missing"), kSet.remove("missing"))
        assertEquals(lSet.size, kSet.size)
        assertEquals(lSet.contains("alpha"), kSet.contains("alpha"))

        val kBoost = BoostAttributeImpl().apply { setBoost(2.75f) }
        val lBoost = LuceneBoostAttributeImpl().apply { setBoost(2.75f) }
        assertEquals(lBoost.getBoost(), kBoost.getBoost())
        assertEquals(lBoost.reflectAsString(false), kBoost.reflectAsString(false))
        kBoost.clear()
        lBoost.clear()
        assertEquals(lBoost.getBoost(), kBoost.getBoost())

        val kMaxBoost = MaxNonCompetitiveBoostAttributeImpl().apply {
            setMaxNonCompetitiveBoost(1.5f)
            setCompetitiveTerm("cat".encodeToByteArray())
        }
        val lMaxBoost = LuceneMaxNonCompetitiveBoostAttributeImpl().apply {
            setMaxNonCompetitiveBoost(1.5f)
            setCompetitiveTerm(LuceneBytesRef("cat"))
        }
        assertEquals(lMaxBoost.getMaxNonCompetitiveBoost(), kMaxBoost.getMaxNonCompetitiveBoost())
        assertEquals(lMaxBoost.getCompetitiveTerm().utf8ToString(), kMaxBoost.getCompetitiveTerm()?.decodeToString())
        kMaxBoost.clear()
        lMaxBoost.clear()
        assertEquals(lMaxBoost.getMaxNonCompetitiveBoost(), kMaxBoost.getMaxNonCompetitiveBoost())
    }

    @Test
    fun featureBuffersAndConstantScoreScorerMatchLucene() {
        val kFeat = DocAndFloatFeatureBuffer().apply {
            growNoCopy(4)
            docs[0] = 0; features[0] = 1.25f
            docs[1] = 1; features[1] = 2.50f
            docs[2] = 2; features[2] = 3.75f
            size = 3
        }
        val lFeat = LuceneDocAndFloatFeatureBuffer().apply {
            growNoCopy(4)
            docs[0] = 0; features[0] = 1.25f
            docs[1] = 1; features[1] = 2.50f
            docs[2] = 2; features[2] = 3.75f
            size = 3
        }
        val kBits = object : Bits {
            override fun get(index: Int): Boolean = index != 1
            override val length: Int = 3
        }
        val lBits = object : LuceneBits {
            override fun get(index: Int): Boolean = index != 1
            override fun length(): Int = 3
        }
        kFeat.apply(kBits)
        lFeat.apply(lBits)
        assertEquals(lFeat.size, kFeat.size)
        assertEquals(lFeat.docs.take(lFeat.size), kFeat.docs.take(kFeat.size))
        assertEquals(lFeat.features.take(lFeat.size), kFeat.features.take(kFeat.size))

        val kAcc = DocAndScoreAccBuffer().apply { copyFrom(kFeat) }
        val lAcc = LuceneDocAndScoreAccBuffer().apply { copyFrom(lFeat) }
        assertEquals(lAcc.size, kAcc.size)
        assertEquals(lAcc.docs.take(lAcc.size), kAcc.docs.take(kAcc.size))
        assertEquals(lAcc.scores.take(lAcc.size), kAcc.scores.take(kAcc.size))

        val kScorer = ConstantScoreScorer(1.5f, ScoreMode.TOP_SCORES, IntArrayDocIdSetIterator(intArrayOf(0, 1, 2)))
        val lScorer = LuceneConstantScoreScorer(1.5f, LuceneScoreMode.TOP_SCORES, LuceneDocIdSetIterator.all(3))
        assertEquals(lScorer.getMaxScore(Int.MAX_VALUE), kScorer.getMaxScore(Int.MAX_VALUE))
        kScorer.setMinCompetitiveScoreValue(2.0f)
        lScorer.setMinCompetitiveScore(2.0f)
        assertEquals(LuceneDocIdSetIterator.NO_MORE_DOCS, lScorer.iterator().nextDoc())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, kScorer.iterator().nextDoc())
    }

    @Test
    fun skipBlockRangeIteratorMatchesLucene() {
        val kSkipper = object : DocValuesSkipper() {
            private var b = 0
            private val minD = intArrayOf(0, 2, 4)
            private val maxD = intArrayOf(1, 3, 5)
            private val minV = longArrayOf(10L, 25L, 50L)
            private val maxV = longArrayOf(15L, 35L, 60L)
            override fun advance(target: Int) {
                while (b < 3 && maxD[b] < target) b++
            }
            override fun numLevels(): Int = 1
            override fun minDocID(level: Int): Int = if (b < 3) minD[b] else DocIdSetIterator.NO_MORE_DOCS
            override fun maxDocID(level: Int): Int = if (b < 3) maxD[b] else DocIdSetIterator.NO_MORE_DOCS
            override fun docCount(level: Int): Int = if (b < 3) 2 else 0
            override fun minValue(level: Int): Long = minV[b]
            override fun maxValue(level: Int): Long = maxV[b]
            override fun docCount(): Int = 6
            override fun minValue(): Long = 10L
            override fun maxValue(): Long = 60L
        }
        val lSkipper = object : LuceneDocValuesSkipper() {
            private var b = 0
            private val minD = intArrayOf(0, 2, 4)
            private val maxD = intArrayOf(1, 3, 5)
            private val minV = longArrayOf(10L, 25L, 50L)
            private val maxV = longArrayOf(15L, 35L, 60L)
            override fun advance(target: Int) {
                while (b < 3 && maxD[b] < target) b++
            }
            override fun numLevels(): Int = 1
            override fun minDocID(level: Int): Int = if (b < 3) minD[b] else LuceneDocIdSetIterator.NO_MORE_DOCS
            override fun maxDocID(level: Int): Int = if (b < 3) maxD[b] else LuceneDocIdSetIterator.NO_MORE_DOCS
            override fun docCount(level: Int): Int = if (b < 3) 2 else 0
            override fun minValue(level: Int): Long = minV[b]
            override fun maxValue(level: Int): Long = maxV[b]
            override fun docCount(): Int = 6
            override fun minValue(): Long = 10L
            override fun maxValue(): Long = 60L
        }

        val kIt = SkipBlockRangeIterator(kSkipper, 30L, 70L)
        val lIt = LuceneSkipBlockRangeIterator(lSkipper, 30L, 70L)

        assertEquals(lIt.nextDoc(), kIt.nextDoc())
        assertEquals(lIt.match.name, kIt.getMatch().name)
        assertEquals(lIt.blockEnd(), kIt.blockEnd())
        assertEquals(lIt.docIDRunEnd(), kIt.docIDRunEnd())

        assertEquals(lIt.advance(4), kIt.advance(4))
        assertEquals(lIt.match.name, kIt.getMatch().name)
        assertEquals(lIt.blockEnd(), kIt.blockEnd())
        assertEquals(lIt.docIDRunEnd(), kIt.docIDRunEnd())
    }

    @Test
    fun pointRangeQueryAndFuzzyTermsEnumMatchLucene() {
        val kIndex = InMemoryIndex()
        val lDir = LuceneByteBuffersDirectory()
        val lWriter = LuceneIndexWriter(lDir, LuceneIndexWriterConfig(LuceneStandardAnalyzer()))

        val docs = listOf(
            "apache lucene search" to 5,
            "apache kucene core" to 15,
            "lucene index engine" to 25,
        )
        for ((text, scoreVal) in docs) {
            kIndex.addDocument(
                Document(
                    listOf(
                        TextField("body", text),
                        IntPoint.field("score", scoreVal),
                    ),
                ),
            )
            lWriter.addDocument(
                LuceneDocument().apply {
                    add(LuceneTextField("body", text, LuceneField.Store.NO))
                    add(LuceneIntPoint("score", scoreVal))
                },
            )
        }
        lWriter.close()

        val kSearcher = IndexSearcher(kIndex.asReader())
        val lReader = LuceneDirectoryReader.open(lDir)
        val lSearcher = LuceneIndexSearcher(lReader)

        val kPointRange = PointRangeQuery(
            fieldName = "score",
            lowerPoint = IntPoint.pack(10),
            upperPoint = IntPoint.pack(20),
            numDims = 1,
        )
        val lPointRange = LuceneIntPoint.newRangeQuery("score", 10, 20)
        val kHits = kSearcher.search(kPointRange, 10)
        val lHits = lSearcher.search(lPointRange, 10)
        assertEquals(lHits.totalHits.value().toInt(), kHits.totalHits)
        assertEquals(lHits.scoreDocs.map { it.doc }, kHits.scoreDocs.map { it.docId })

        val lTerms = LuceneMultiTerms.getTerms(lReader, "body")!!
        val lFuzzy = LuceneFuzzyTermsEnum(lTerms, LuceneTerm("body", "lucne"), 2, 0, true)
        val lBoosts = LinkedHashMap<String, Float>()
        while (true) {
            val br = lFuzzy.next() ?: break
            lBoosts[br.utf8ToString()] = lFuzzy.getBoost()
        }

        val kTerms = kSearcher.leaves.first().reader.terms("body")!!
        val kFuzzy = FuzzyTermsEnum(kTerms, "lucne", maxEdits = 2, prefixLength = 0, transpositions = true)
        val kBoosts = LinkedHashMap<String, Float>()
        while (true) {
            val t = kFuzzy.next() ?: break
            kBoosts[t] = kFuzzy.getBoost()
        }

        assertEquals(lBoosts.keys, kBoosts.keys)
        for ((term, lb) in lBoosts) {
            val kb = kBoosts.getValue(term)
            assertTrue(abs(lb - kb) < 1e-6f, "boost mismatch for $term: lucene=$lb kucene=$kb")
        }

        lReader.close()
        lDir.close()
    }
}
