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

import com.oddlyclever.kucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.DurationUnit

class MonitorGapClosureTest {
    @Test
    fun monitorConfigurationAccessorsAndReadOnlyMode() {
        val cfg = MonitorConfiguration()
        assertEquals(5000, cfg.getQueryUpdateBufferSize())
        assertEquals(5L, cfg.getPurgeFrequency())
        assertEquals(DurationUnit.MINUTES, cfg.getPurgeFrequencyUnits())
        assertEquals(false, cfg.isReadOnly())
        assertNull(cfg.getQuerySerializer())
        assertNotNull(cfg.getDirectoryProvider())

        val dir = ByteBuffersDirectory()
        val serializer = MonitorQuerySerializer.fromParser { TermQuery("body", it) }
        val decomposer = QueryDecomposer()
        assertSame(cfg, cfg.setDirectoryProvider({ dir }, serializer, readOnly = true))
        assertEquals(true, cfg.isReadOnly())
        assertSame(serializer, cfg.getQuerySerializer())
        assertSame(dir, cfg.getDirectoryProvider().invoke())
        assertSame(cfg, cfg.setDirectoryProvider({ dir }, null))
        assertNull(cfg.getQuerySerializer())
        assertSame(cfg, cfg.setPurgeFrequency(10L, DurationUnit.SECONDS))
        assertEquals(10L, cfg.getPurgeFrequency())
        assertEquals(DurationUnit.SECONDS, cfg.getPurgeFrequencyUnits())
        assertSame(cfg, cfg.setQueryUpdateBufferSize(250))
        assertEquals(250, cfg.getQueryUpdateBufferSize())
        cfg.queryDecomposer = decomposer
        assertSame(decomposer, cfg.queryDecomposer)

        assertFailsWith<IllegalArgumentException> { cfg.setQueryUpdateBufferSize(0) }
        assertFailsWith<IllegalArgumentException> { cfg.setPurgeFrequency(-1L, DurationUnit.SECONDS) }

        Monitor(StandardAnalyzer, TermFilteredPresearcher(), cfg).use { ro ->
            assertFailsWith<UnsupportedOperationException> {
                ro.register(MonitorQuery("q1", TermQuery("body", "alpha")))
            }
            assertFailsWith<UnsupportedOperationException> { ro.deleteById("q1") }
            assertFailsWith<UnsupportedOperationException> { ro.clear() }
        }
    }

    @Test
    fun monitorCacheStatsPurgeAndTimingMatcher() {
        var purgedCalls = 0
        Monitor().use { monitor ->
            monitor.addQueryIndexUpdateListener(
                object : MonitorUpdateListener {
                    override fun onPurge() {
                        purgedCalls++
                    }
                },
            )
            val initialStats = monitor.getQueryCacheStats()
            assertEquals(0, initialStats.queries)
            assertEquals(0, initialStats.cachedQueries)
            assertEquals(-1L, initialStats.lastPurged)

            monitor.register(
                MonitorQuery("q1", TermQuery("body", "alpha")),
                MonitorQuery("q2", TermQuery("body", "beta")),
            )
            val populated = monitor.getQueryCacheStats()
            assertEquals(2, populated.queries)
            assertEquals(2, populated.cachedQueries)
            assertEquals(-1L, populated.lastPurged)

            monitor.deleteById("q2")
            monitor.purgeCache()
            assertEquals(1, purgedCalls)
            val afterPurge = monitor.getQueryCacheStats()
            assertEquals(1, afterPurge.queries)
            assertEquals(1, afterPurge.cachedQueries)
            assertTrue(afterPurge.lastPurged > 0L)

            val recorded = LinkedHashMap<String, Long>()
            val timingFactory = QueryTimeListener.timingMatcher(
                QueryMatch.SIMPLE_MATCHER,
                QueryTimeListener { id, ns -> recorded[id] = ns },
            )
            val doc = Document(listOf(TextField("body", "alpha omega")))
            val matches = monitor.match(doc, timingFactory)
            assertTrue(matches.matches("q1") != null)
            assertEquals(setOf("q1"), recorded.keys)
            assertTrue(recorded.getValue("q1") >= 0L)
        }
    }

    @Test
    fun regexpAndCustomQueryHandlerWrapTermStream() {
        val passthroughHandler = object : CustomQueryHandler {
            override fun handleQuery(query: Query, termWeightor: TermWeightor): QueryTree? = null
        }
        val baseStream = TokenStream.fromTokens(listOf(Token("abc", position = 0, startOffset = 0, endOffset = 3)))
        assertSame(baseStream, passthroughHandler.wrapTermStream("body", baseStream))

        val handler = RegexpQueryHandler(
            ngramSuffix = "XX",
            maxTokenSize = 4,
            wildcardToken = "__WILDCARD__",
            excludedFields = setOf("skip"),
        )
        val excluded = TokenStream.fromTokens(listOf(Token("abc", position = 0, startOffset = 0, endOffset = 3)))
        assertSame(excluded, handler.wrapTermStream("skip", excluded))

        val stream = TokenStream.fromTokens(
            listOf(
                Token("ab", position = 0, startOffset = 0, endOffset = 2),
                Token("toolong", position = 1, startOffset = 3, endOffset = 10),
            ),
        )
        val wrapped = handler.wrapTermStream("body", stream)
        val terms = wrapped.drainToTokens().map { it.term }
        assertTrue("ab" in terms)
        assertTrue("abXX" in terms)
        assertTrue("aXX" in terms)
        assertTrue("bXX" in terms)
        assertTrue("XX" in terms)
        assertTrue("toolong" in terms)
        assertTrue("__WILDCARD__" in terms)
    }
}
