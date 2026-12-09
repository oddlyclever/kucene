package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import org.apache.lucene.search.suggest.InputIterator
import org.apache.lucene.search.suggest.Lookup
import org.apache.lucene.search.suggest.fst.FSTCompletionLookup as LuceneFSTCompletionLookup
import org.apache.lucene.search.suggest.fst.WFSTCompletionLookup as LuceneWFSTCompletionLookup
import org.apache.lucene.search.suggest.tst.TSTLookup as LuceneTSTLookup
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneCompletionLookupsParityTest {
    private val corpus = listOf(
        SuggestEntry("apple", 10),
        SuggestEntry("application", 50),
        SuggestEntry("app", 5),
        SuggestEntry("apply", 30),
        SuggestEntry("apricot", 40),
        SuggestEntry("april", 40),
        SuggestEntry("caf\u00E9", 25),
        SuggestEntry("cafe", 15),
        SuggestEntry("search", 90),
        SuggestEntry("searcher", 60),
        SuggestEntry("searching", 20),
        SuggestEntry("season", 35),
        SuggestEntry("zebra", 1),
    )

    private fun toLuceneIterator(entries: List<SuggestEntry>): InputIterator =
        object : InputIterator {
            private var idx = -1
            override fun next(): BytesRef? {
                idx++
                return if (idx < entries.size) BytesRef(entries[idx].term) else null
            }
            override fun weight(): Long = entries[idx].weight
            override fun payload(): BytesRef? = null
            override fun hasPayloads(): Boolean = false
            override fun contexts(): MutableSet<BytesRef>? = null
            override fun hasContexts(): Boolean = false
        }

    private fun toPairs(results: List<Lookup.LookupResult>): List<Pair<String, Long>> =
        results.map { it.key.toString() to it.value }

    private fun kToPairs(results: List<LookupResult>): List<Pair<String, Long>> =
        results.map { it.key to it.weight }

    @Test
    fun tstLookupMatchesLucene() {
        ByteBuffersDirectory().use { tempDir ->
            val lTst = LuceneTSTLookup(tempDir, "tst")
            lTst.build(toLuceneIterator(corpus))

            val kTst = TSTLookup()
            kTst.build(corpus)

            assertEquals(lTst.count, kTst.count)
            for (e in corpus) {
                assertEquals((lTst.get(e.term) as? Number)?.toLong(), kTst.get(e.term), "get(${e.term})")
            }

            val prefixes = listOf("a", "ap", "app", "se", "sea", "caf", "z", "missing")
            for (onlyMorePopular in listOf(true, false)) {
                for (prefix in prefixes) {
                    for (num in listOf(1, 3, 10)) {
                        val lRes = lTst.lookup(prefix, null, onlyMorePopular, num)
                        val kRes = kTst.lookup(prefix, num, onlyMorePopular = onlyMorePopular)
                        assertEquals(
                            toPairs(lRes),
                            kToPairs(kRes),
                            "TST parity mismatch (onlyMorePopular=$onlyMorePopular, prefix='$prefix', num=$num)",
                        )
                    }
                }
            }

            // Store/load round-trip preserves exact parity
            val out = ByteArrayDataOutput()
            kTst.store(out)
            val kReloaded = TSTLookup().apply { load(ByteArrayDataInput(out.toByteArray())) }
            assertEquals(
                toPairs(lTst.lookup("app", null, true, 5)),
                kToPairs(kReloaded.lookup("app", 5, onlyMorePopular = true)),
            )
        }
    }

    @Test
    fun wfstCompletionLookupMatchesLucene() {
        val withDups = corpus + listOf(
            SuggestEntry("application", 75),
            SuggestEntry("apply", 12),
        )
        ByteBuffersDirectory().use { tempDir ->
            for (exactFirst in listOf(true, false)) {
                val lWfst = LuceneWFSTCompletionLookup(tempDir, "wfst", exactFirst)
                lWfst.build(toLuceneIterator(withDups))

                val kWfst = WFSTCompletionLookup(exactFirst = exactFirst)
                kWfst.build(withDups)

                assertEquals(lWfst.count, kWfst.count)
                for (e in withDups) {
                    assertEquals((lWfst.get(e.term) as? Number)?.toLong(), kWfst.get(e.term), "get(${e.term})")
                }

                for (prefix in listOf("", "a", "ap", "app", "se", "sea", "caf", "z", "missing")) {
                    for (num in listOf(1, 3, 10)) {
                        val lRes = lWfst.lookup(prefix, null, false, num)
                        val kRes = kWfst.lookup(prefix, num, onlyMorePopular = false)
                        assertEquals(
                            toPairs(lRes),
                            kToPairs(kRes),
                            "WFST parity mismatch (exactFirst=$exactFirst, prefix='$prefix', num=$num)",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun fstCompletionLookupMatchesLucene() {
        ByteBuffersDirectory().use { tempDir ->
            for (buckets in listOf(4, 10)) {
                for (exactFirst in listOf(true, false)) {
                    val lFst = LuceneFSTCompletionLookup(tempDir, "fst_$buckets", buckets, exactFirst)
                    lFst.build(toLuceneIterator(corpus))

                    val kFst = FSTCompletionLookup(buckets = buckets, exactMatchFirst = exactFirst)
                    kFst.build(corpus)

                    assertEquals(lFst.count, kFst.count)
                    for (e in corpus) {
                        assertEquals((lFst.get(e.term) as? Number)?.toLong(), kFst.get(e.term), "get(${e.term})")
                    }

                    for (higherFirst in listOf(true, false)) {
                        for (prefix in listOf("a", "ap", "app", "se", "sea", "caf", "z", "missing")) {
                            for (num in listOf(1, 3, 10)) {
                                val lRes = lFst.lookup(prefix, null, higherFirst, num)
                                val kRes = kFst.lookup(prefix, num, higherWeightsFirst = higherFirst)
                                assertEquals(
                                    toPairs(lRes),
                                    kToPairs(kRes),
                                    "FSTCompletion parity mismatch (buckets=$buckets, exactFirst=$exactFirst, higherFirst=$higherFirst, prefix='$prefix', num=$num)",
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
