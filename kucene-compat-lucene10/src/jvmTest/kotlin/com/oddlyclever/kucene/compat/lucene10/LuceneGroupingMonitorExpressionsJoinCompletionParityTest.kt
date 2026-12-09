package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.CollectedSearchGroup
import com.oddlyclever.kucene.ConcurrentQueryLoader
import com.oddlyclever.kucene.Document as KuceneDocument
import com.oddlyclever.kucene.ExpressionMath
import com.oddlyclever.kucene.Monitor
import com.oddlyclever.kucene.MonitorQuery
import com.oddlyclever.kucene.QueryMatch as KuceneQueryMatch
import com.oddlyclever.kucene.SearchGroup
import com.oddlyclever.kucene.SeekingTermSetTermsEnum
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.TermQuery as KuceneTermQuery
import com.oddlyclever.kucene.TextField as KuceneTextField
import com.oddlyclever.kucene.VariableContext
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.expressions.js.ExpressionMath as LuceneExpressionMath
import org.apache.lucene.expressions.js.VariableContext as LuceneVariableContext
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.monitor.ConcurrentQueryLoader as LuceneConcurrentQueryLoader
import org.apache.lucene.monitor.Monitor as LuceneMonitor
import org.apache.lucene.monitor.MonitorQuery as LuceneMonitorQuery
import org.apache.lucene.monitor.QueryMatch
import org.apache.lucene.monitor.TermFilteredPresearcher
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.join.SeekingTermSetTermsEnum as LuceneSeekingTermSetTermsEnum
import org.apache.lucene.store.FSDirectory
import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.BytesRefHash
import java.nio.file.Files
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneGroupingMonitorExpressionsJoinCompletionParityTest {

    @Test
    fun expressionMathAndVariableContextMatchLucene106() {
        val coords = listOf(
            doubleArrayOf(45.5017, -73.5673, 43.6532, -79.3832),
            doubleArrayOf(0.0, 179.5, 0.0, -179.5),
            doubleArrayOf(35.6762, 139.6503, -33.8688, 151.2093),
        )
        for (c in coords) {
            assertEquals(
                LuceneExpressionMath.haversinKilometers(c[0], c[1], c[2], c[3]),
                ExpressionMath.haversinKilometers(c[0], c[1], c[2], c[3]),
                1e-12,
            )
        }

        val variables = listOf(
            "foo",
            "foo.bar",
            "doc['scores'][0]",
            "root.nested['k\\'1\\\\2'][3].length()",
            "arr[0][10].val",
        )
        for (v in variables) {
            val lCtx = LuceneVariableContext.parse(v)
            val kCtx = VariableContext.parse(v)
            assertEquals(lCtx.size, kCtx.size, v)
            for (i in lCtx.indices) {
                assertEquals(lCtx[i].type.name, kCtx[i].type.name, "$v[$i].type")
                assertEquals(lCtx[i].text, kCtx[i].text, "$v[$i].text")
                assertEquals(lCtx[i].integer, kCtx[i].integer, "$v[$i].integer")
            }
        }
    }

    @Test
    fun concurrentQueryLoaderAndCollectedSearchGroupMatchLucene106() {
        LuceneMonitor(LuceneStandardAnalyzer(), TermFilteredPresearcher()).use { lMon ->
            Monitor().use { kMon ->
                val pool = Executors.newFixedThreadPool(2)
                try {
                    LuceneConcurrentQueryLoader(lMon, 2, 4).use { lLoader ->
                        ConcurrentQueryLoader(
                            kMon,
                            batchSize = 2,
                            dispatch = { tasks ->
                                val futs = tasks.map { t -> pool.submit { t() } }
                                for (f in futs) f.get()
                            },
                        ).use { kLoader ->
                            for ((id, term) in listOf("q1" to "alpha", "q2" to "beta", "q3" to "gamma", "q4" to "delta")) {
                                lLoader.add(LuceneMonitorQuery(id, LuceneTermQuery(Term("f", term))))
                                kLoader.add(MonitorQuery(id, KuceneTermQuery("f", term)))
                            }
                        }
                    }
                    val lRes = lMon.match(
                        LuceneDocument().apply { add(LuceneTextField("f", "beta delta", LuceneField.Store.NO)) },
                        QueryMatch.SIMPLE_MATCHER,
                    )
                    val kRes = kMon.match(
                        KuceneDocument(listOf(KuceneTextField("f", "beta delta"))),
                        KuceneQueryMatch.SIMPLE_MATCHER,
                    )
                    assertEquals(
                        lRes.matches.map { it.queryId }.toSet(),
                        kRes.matches.map { it.queryId }.toSet(),
                    )
                } finally {
                    pool.shutdownNow()
                }
            }
        }

        val csg = CollectedSearchGroup("g", listOf(1), topDoc = 2, comparatorSlot = 0)
        val merged = SearchGroup.merge(listOf(listOf<SearchGroup<String>>(csg)), 0, 1, Sort.RELEVANCE)
        assertEquals(listOf("g"), merged.map { it.groupValue })
    }

    @Test
    fun seekingTermSetTermsEnumMatchesLucene106OverDiskIndex() {
        val tempDir = Files.createTempDirectory("kucene-seeking-terms")
        try {
            FSDirectory.open(tempDir).use { dir ->
                IndexWriter(dir, IndexWriterConfig(LuceneStandardAnalyzer())).use { w ->
                    w.addDocument(LuceneDocument().apply {
                        for (t in listOf("alpha", "beta", "gamma", "delta", "café", "日本")) {
                            add(LuceneStringField("k", t, LuceneField.Store.NO))
                        }
                    })
                    w.addDocument(LuceneDocument().apply {
                        for (t in listOf("beta", "gamma", "epsilon", "日本")) {
                            add(LuceneStringField("k", t, LuceneField.Store.NO))
                        }
                    })
                }
            }

            val targets = listOf("gamma", "beta", "absent1", "日本", "absent2")
            FSDirectory.open(tempDir).use { lDir ->
                MMapDirectory(tempDir).use { kDir ->
                    DirectoryReader.open(lDir).use { lr ->
                        Lucene10IndexReader.open(kDir).use { kr ->
                            val lTerms = lr.leaves().single().reader().terms("k")!!
                            val kTerms = kr.asStoreReader().leaves().single().reader.terms("k")!!

                            val hash = BytesRefHash()
                            for (t in targets) hash.add(BytesRef(t))
                            val sortedOrds = hash.sort()
                            val lSeek = LuceneSeekingTermSetTermsEnum(lTerms.iterator(), hash, sortedOrds)
                            val kSeek = SeekingTermSetTermsEnum(kTerms.iterator(), targets)

                            val lOut = ArrayList<Pair<String, Int>>()
                            while (true) {
                                val b = lSeek.next() ?: break
                                lOut.add(b.utf8ToString() to lSeek.docFreq())
                            }
                            val kOut = ArrayList<Pair<String, Int>>()
                            while (true) {
                                val t = kSeek.next() ?: break
                                kOut.add(t to kSeek.docFreq())
                            }
                            assertEquals(lOut, kOut)
                        }
                    }
                }
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
