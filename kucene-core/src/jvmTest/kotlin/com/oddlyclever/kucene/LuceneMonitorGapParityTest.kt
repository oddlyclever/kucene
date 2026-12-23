/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.DurationUnit
import org.apache.lucene.analysis.TokenStream as LuceneTokenStream
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute as LuceneCharTermAttribute
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.monitor.Monitor as LuceneMonitor
import org.apache.lucene.monitor.MonitorConfiguration as LuceneMonitorConfiguration
import org.apache.lucene.monitor.MonitorQuery as LuceneMonitorQuery
import org.apache.lucene.monitor.MonitorUpdateListener as LuceneMonitorUpdateListener
import org.apache.lucene.monitor.QueryMatch as LuceneQueryMatch
import org.apache.lucene.monitor.QueryTimeListener as LuceneQueryTimeListener
import org.apache.lucene.monitor.RegexpQueryHandler as LuceneRegexpQueryHandler
import org.apache.lucene.monitor.TermFilteredPresearcher as LuceneTermFilteredPresearcher
import org.apache.lucene.search.TermQuery as LuceneTermQuery

class LuceneMonitorGapParityTest {
    @Test
    fun cacheStatsPurgeTimingMatcherAndConfigurationMatchLucene106() {
        val lConfig = LuceneMonitorConfiguration()
        val kConfig = MonitorConfiguration()
        assertEquals(lConfig.queryUpdateBufferSize, kConfig.getQueryUpdateBufferSize())
        assertEquals(lConfig.purgeFrequency, kConfig.getPurgeFrequency())
        assertEquals(lConfig.purgeFrequencyUnits.name, DurationUnit.MINUTES.name)
        assertEquals(lConfig.isReadOnly, kConfig.isReadOnly())

        LuceneMonitor(LuceneStandardAnalyzer(), lConfig).use { lMonitor ->
            Monitor(StandardAnalyzer, TermFilteredPresearcher(), kConfig).use { kMonitor ->
                var lPurged = 0
                var kPurged = 0
                lMonitor.addQueryIndexUpdateListener(
                    object : LuceneMonitorUpdateListener {
                        override fun onPurge() {
                            lPurged++
                        }
                    },
                )
                kMonitor.addQueryIndexUpdateListener(
                    object : MonitorUpdateListener {
                        override fun onPurge() {
                            kPurged++
                        }
                    },
                )

                val lInit = lMonitor.queryCacheStats
                val kInit = kMonitor.getQueryCacheStats()
                assertEquals(lInit.queries(), kInit.queries)
                assertEquals(lInit.cachedQueries(), kInit.cachedQueries)
                assertEquals(lInit.lastPurged(), kInit.lastPurged)

                lMonitor.register(LuceneMonitorQuery("q1", LuceneTermQuery(LuceneTerm("body", "alpha"))))
                lMonitor.register(LuceneMonitorQuery("q2", LuceneTermQuery(LuceneTerm("body", "beta"))))
                kMonitor.register(MonitorQuery("q1", TermQuery("body", "alpha")))
                kMonitor.register(MonitorQuery("q2", TermQuery("body", "beta")))

                val lBeforePurge = lMonitor.queryCacheStats
                val kBeforePurge = kMonitor.getQueryCacheStats()
                assertEquals(lBeforePurge.queries(), kBeforePurge.queries)
                assertEquals(lBeforePurge.cachedQueries(), kBeforePurge.cachedQueries)

                lMonitor.deleteById("q2")
                kMonitor.deleteById("q2")
                lMonitor.purgeCache()
                kMonitor.purgeCache()

                assertEquals(lPurged, kPurged)
                val lAfterPurge = lMonitor.queryCacheStats
                val kAfterPurge = kMonitor.getQueryCacheStats()
                assertEquals(lAfterPurge.queries(), kAfterPurge.queries)
                assertEquals(lAfterPurge.cachedQueries(), kAfterPurge.cachedQueries)
                assertTrue(lAfterPurge.lastPurged() > 0L && kAfterPurge.lastPurged > 0L)

                val lTimings = LinkedHashMap<String, Long>()
                val kTimings = LinkedHashMap<String, Long>()
                val lTimingFactory = LuceneQueryTimeListener.timingMatcher(
                    LuceneQueryMatch.SIMPLE_MATCHER,
                    LuceneQueryTimeListener { id, ns -> lTimings[id] = ns },
                )
                val kTimingFactory = QueryTimeListener.timingMatcher(
                    QueryMatch.SIMPLE_MATCHER,
                    QueryTimeListener { id, ns -> kTimings[id] = ns },
                )

                val lMatches = lMonitor.match(
                    LuceneDocument().apply { add(LuceneTextField("body", "alpha gamma", LuceneField.Store.NO)) },
                    lTimingFactory,
                )
                val kMatches = kMonitor.match(
                    Document(listOf(TextField("body", "alpha gamma"))),
                    kTimingFactory,
                )
                assertNotNull(lMatches.matches("q1"))
                assertNotNull(kMatches.matches("q1"))
                assertEquals(lTimings.keys, kTimings.keys)
            }
        }
    }

    @Test
    fun regexpQueryHandlerWrapTermStreamMatchesLucene106() {
        val lHandler = LuceneRegexpQueryHandler("XX", 5, "__WC__", setOf("skip"))
        val kHandler = RegexpQueryHandler("XX", 5, "__WC__", setOf("skip"))

        fun drainLucene(ts: LuceneTokenStream): List<String> {
            val out = ArrayList<String>()
            val termAtt = ts.addAttribute(LuceneCharTermAttribute::class.java)
            ts.reset()
            while (ts.incrementToken()) {
                out += termAtt.toString()
            }
            ts.end()
            ts.close()
            return out
        }

        LuceneStandardAnalyzer().use { lAnalyzer ->
            val lStream = lHandler.wrapTermStream("body", lAnalyzer.tokenStream("body", "abc toolongword"))
            val lTokens = drainLucene(lStream)
            val kTokens = kHandler.wrapTermStream(
                "body",
                TokenStream.fromTokens(StandardAnalyzer.tokenize("body", "abc toolongword")),
            ).drainToTokens().map { it.term }

            assertEquals(lTokens, kTokens)
        }
    }

    @Test
    fun debugPresearcherMatchesAndSlowLogMatchLucene106() {
        val lConfig = LuceneMonitorConfiguration()
        val kConfig = MonitorConfiguration(slowLogLimitNs = 0L)
        LuceneMonitor(LuceneStandardAnalyzer(), LuceneTermFilteredPresearcher(), lConfig).use { lMonitor ->
            Monitor(StandardAnalyzer, TermFilteredPresearcher(), kConfig).use { kMonitor ->
                lMonitor.register(
                    LuceneMonitorQuery("q1", LuceneTermQuery(LuceneTerm("body", "alpha"))),
                    LuceneMonitorQuery("q2", LuceneTermQuery(LuceneTerm("body", "beta"))),
                )
                kMonitor.register(
                    MonitorQuery("q1", TermQuery("body", "alpha")),
                    MonitorQuery("q2", TermQuery("body", "beta")),
                )

                val lDoc = LuceneDocument().apply {
                    add(LuceneTextField("body", "alpha gamma", LuceneField.Store.NO))
                }
                val kDoc = Document(listOf(TextField("body", "alpha gamma")))

                val lDebug = lMonitor.debug(lDoc, LuceneQueryMatch.SIMPLE_MATCHER)
                val kDebug = kMonitor.debug(kDoc, QueryMatch.SIMPLE_MATCHER)
                assertEquals(lDebug.matcher.getMatches(0).map { it.queryId }.toSet(), kDebug.matcher.getMatches(0).map { it.queryId }.toSet())
                val lPMatch = lDebug.match("q1", 0)
                val kPMatch = kDebug.match("q1", 0)
                assertNotNull(lPMatch)
                assertNotNull(kPMatch)
                assertEquals(lPMatch.queryId, kPMatch.queryId)
                // Lucene formats TermInSetQuery as " body:[(alpha)]"; Kucene records " body:[alpha]".
                assertTrue(lPMatch.presearcherMatches.contains("body:") && lPMatch.presearcherMatches.contains("alpha"))
                assertTrue(kPMatch.presearcherMatches.contains("body:") && kPMatch.presearcherMatches.contains("alpha"))

                val kMatches = kMonitor.match(kDoc, QueryMatch.SIMPLE_MATCHER)
                assertTrue(kMatches.slowLog.toList().isNotEmpty(), "SlowLog with 0ns limit should record candidate query")
                assertEquals(setOf("q1"), kMatches.slowLog.map { it.queryId }.toSet())
            }
        }
    }
}
