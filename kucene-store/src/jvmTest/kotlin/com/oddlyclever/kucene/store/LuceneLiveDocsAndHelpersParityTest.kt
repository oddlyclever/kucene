package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.index.DenseLiveDocs
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.SparseFixedBitSet
import com.oddlyclever.kucene.store.index.SparseLiveDocs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.apache.lucene.search.DocIdSetIterator as LuceneDocIdSetIterator
import org.apache.lucene.util.DenseLiveDocs as LuceneDenseLiveDocs
import org.apache.lucene.util.FixedBitSet as LuceneFixedBitSet
import org.apache.lucene.util.MapOfSets as LuceneMapOfSets
import org.apache.lucene.util.MergedIterator as LuceneMergedIterator
import org.apache.lucene.util.RefCount as LuceneRefCount
import org.apache.lucene.util.SetOnce as LuceneSetOnce
import org.apache.lucene.util.SparseFixedBitSet as LuceneSparseFixedBitSet
import org.apache.lucene.util.SparseLiveDocs as LuceneSparseLiveDocs

class LuceneLiveDocsAndHelpersParityTest {
    @Test
    fun denseAndSparseLiveDocsMatchLucene106() {
        val maxDoc = 130
        val deleted = setOf(0, 7, 63, 64, 99, 129)

        val lDenseBits = LuceneFixedBitSet(maxDoc).apply { set(0, maxDoc); deleted.forEach { clear(it) } }
        val kDenseBits = FixedBitSet(maxDoc).apply { set(0, maxDoc); deleted.forEach { clear(it) } }
        val lDense = LuceneDenseLiveDocs.builder(lDenseBits, maxDoc).build()
        val kDense = DenseLiveDocs.builder(kDenseBits, maxDoc).build()
        assertEquals(lDense.deletedCount(), kDense.deletedCount())
        for (i in 0 until maxDoc) assertEquals(lDense.get(i), kDense.get(i))

        val lLive = ArrayList<Int>().also { out ->
            val it = lDense.liveDocsIterator()
            while (true) {
                val d = it.nextDoc()
                if (d == LuceneDocIdSetIterator.NO_MORE_DOCS) break
                out += d
            }
        }
        val kLive = ArrayList<Int>().also { out ->
            val it = kDense.liveDocsIterator()
            while (true) {
                val d = it.nextDoc()
                if (d == DocIdSetIterator.NO_MORE_DOCS) break
                out += d
            }
        }
        assertEquals(lLive, kLive)

        val lSparseBits = LuceneSparseFixedBitSet(maxDoc).apply { deleted.forEach { set(it) } }
        val kSparseBits = SparseFixedBitSet(maxDoc).apply { deleted.forEach { set(it) } }
        val lSparse = LuceneSparseLiveDocs.builder(lSparseBits, maxDoc).build()
        val kSparse = SparseLiveDocs.builder(kSparseBits, maxDoc).build()
        assertEquals(lSparse.deletedCount(), kSparse.deletedCount())

        val lDel = ArrayList<Int>().also { out ->
            val it = lSparse.deletedDocsIterator()
            while (true) {
                val d = it.nextDoc()
                if (d == LuceneDocIdSetIterator.NO_MORE_DOCS) break
                out += d
            }
        }
        val kDel = ArrayList<Int>().also { out ->
            val it = kSparse.deletedDocsIterator()
            while (true) {
                val d = it.nextDoc()
                if (d == DocIdSetIterator.NO_MORE_DOCS) break
                out += d
            }
        }
        assertEquals(lDel, kDel)

        val lMask = LuceneFixedBitSet(64).apply { set(0, 64) }
        val kMask = FixedBitSet(64).apply { set(0, 64) }
        lSparse.applyMask(lMask, 60)
        kSparse.applyMask(kMask, 60)
        for (i in 0 until 64) assertEquals(lMask.get(i), kMask.get(i))
    }

    @Test
    fun mergedIteratorMapOfSetsSetOnceAndRefCountMatchLucene106() {
        val a = listOf("a", "c", "e", "e")
        val b = listOf("b", "c", "d", "f")
        assertEquals(
            LuceneMergedIterator(a.iterator(), b.iterator()).asSequence().toList(),
            MergedIterator(a.iterator(), b.iterator()).asSequence().toList(),
        )
        assertEquals(
            LuceneMergedIterator(false, a.iterator(), b.iterator()).asSequence().toList(),
            MergedIterator(false, a.iterator(), b.iterator()).asSequence().toList(),
        )

        val lMap = LuceneMapOfSets(HashMap<String, MutableSet<Int>>())
        val kMap = MapOfSets(HashMap<String, MutableSet<Int>>())
        assertEquals(lMap.put("k", 1), kMap.put("k", 1))
        assertEquals(lMap.putAll("k", listOf(1, 2, 3)), kMap.putAll("k", listOf(1, 2, 3)))
        assertEquals(lMap.map, kMap.getMap())

        val lOnce = LuceneSetOnce<String>()
        val kOnce = SetOnce<String>()
        assertEquals(lOnce.trySet("v"), kOnce.trySet("v"))
        assertEquals(lOnce.trySet("w"), kOnce.trySet("w"))
        assertFailsWith<LuceneSetOnce.AlreadySetException> { lOnce.set("x") }
        assertFailsWith<SetOnce.AlreadySetException> { kOnce.set("x") }

        val lRef = LuceneRefCount("obj")
        val kRef = RefCount("obj")
        assertEquals(lRef.refCount, kRef.getRefCount())
        lRef.incRef()
        kRef.incRef()
        assertEquals(lRef.refCount, kRef.getRefCount())
        lRef.decRef()
        kRef.decRef()
        lRef.decRef()
        kRef.decRef()
        assertEquals(lRef.refCount, kRef.getRefCount())
    }
}
