package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MonitorTest {
    @Test
    fun registrationUpdatesDeletionsAndListenersWork() {
        val updates = ArrayList<List<String>>()
        val deletes = ArrayList<List<String>>()
        var clears = 0

        Monitor().use { monitor ->
            monitor.addQueryIndexUpdateListener(
                object : MonitorUpdateListener {
                    override fun afterUpdate(queries: List<MonitorQuery>) {
                        updates.add(queries.map { it.id })
                    }

                    override fun afterDelete(queryIds: List<String>) {
                        deletes.add(queryIds)
                    }

                    override fun afterClear() {
                        clears++
                    }
                },
            )

            monitor.register(
                MonitorQuery("q1", TermQuery("body", "kotlin")),
                MonitorQuery(
                    "q2",
                    BooleanQuery.of(
                        BooleanClause(TermQuery("body", "alpha"), Occur.Should),
                        BooleanClause(TermQuery("body", "beta"), Occur.Should),
                    ),
                ),
            )
            assertEquals(2, monitor.getQueryCount())
            assertEquals(3, monitor.getDisjunctCount())
            assertEquals(setOf("q1", "q2"), monitor.getQueryIds())
            assertNotNull(monitor.getQuery("q1"))
            assertEquals(listOf(listOf("q1", "q2")), updates)

            // Overwrite q1 with a single-branch query
            monitor.register(MonitorQuery("q1", TermQuery("body", "rust")))
            assertEquals(2, monitor.getQueryCount())
            assertEquals(3, monitor.getDisjunctCount())
            assertNull(monitor.match(Document.of(TextField("body", "kotlin")), QueryMatch.SIMPLE_MATCHER).matches("q1"))
            assertNotNull(monitor.match(Document.of(TextField("body", "rust")), QueryMatch.SIMPLE_MATCHER).matches("q1"))

            monitor.deleteById("q2")
            assertEquals(1, monitor.getQueryCount())
            assertEquals(1, monitor.getDisjunctCount())
            assertEquals(listOf(listOf("q2")), deletes)

            monitor.clear()
            assertEquals(0, monitor.getQueryCount())
            assertEquals(0, monitor.getDisjunctCount())
            assertEquals(1, clears)
        }
    }

    @Test
    fun singleAndBatchMatchingScoringAndExplainingWork() {
        Monitor().use { monitor ->
            monitor.register(
                MonitorQuery("term", TermQuery("body", "search")),
                MonitorQuery("phrase", PhraseQuery("body", listOf("quick", "brown", "fox"))),
                MonitorQuery(
                    "disj",
                    BooleanQuery.of(
                        BooleanClause(BoostQuery(TermQuery("body", "kotlin"), 2.0f), Occur.Should),
                        BooleanClause(TermQuery("body", "search"), Occur.Should),
                    ),
                ),
                MonitorQuery(
                    "excluded",
                    BooleanQuery.of(
                        BooleanClause(TermQuery("body", "kotlin"), Occur.Must),
                        BooleanClause(TermQuery("body", "deprecated"), Occur.MustNot),
                    ),
                ),
            )

            val doc1 = Document.of(TextField("body", "Kotlin powers fast search with quick brown fox"))
            val doc2 = Document.of(TextField("body", "Kotlin deprecated legacy notes"))

            val single = monitor.match(doc1, ScoringMatch.DEFAULT_MATCHER)
            assertEquals(4, single.matchCount)
            assertNotNull(single.matches("phrase"))
            val disjScore = assertNotNull(single.matches("disj")).score
            assertTrue(disjScore > assertNotNull(single.matches("term")).score)

            val classic = monitor.match(doc1, ScoringMatch.matchWithSimilarity(ClassicSimilarity()))
            assertEquals(4, classic.matchCount)
            assertTrue(assertNotNull(classic.matches("phrase")).score > 0.0f)

            val explained = monitor.match(doc1, ExplainingMatch.MATCHER)
            val disjExp = assertNotNull(explained.matches("disj")).explanation
            assertTrue(disjExp.isMatch)
            assertEquals("sum of:", disjExp.description)

            val batch = monitor.match(listOf(doc1, doc2), QueryMatch.SIMPLE_MATCHER)
            assertEquals(2, batch.batchSize)
            assertEquals(4, batch.getMatchCount(0))
            assertEquals(1, batch.getMatchCount(1))
            assertNotNull(batch.matches("disj", 1))
            assertNull(batch.matches("excluded", 1))

            val debugResult = monitor.debug(doc1, QueryMatch.SIMPLE_MATCHER)
            assertNotNull(debugResult.match("phrase", 0))
            assertTrue(assertNotNull(debugResult.match("phrase", 0)).presearcherMatches.contains("body:"))
        }
    }

    @Test
    fun presearchersMultipassFilterFieldsAndRegexpHandlerPruneCandidates() {
        val qPhrase = MonitorQuery("p1", PhraseQuery("body", listOf("superconducting", "magnet")))
        val qOther = MonitorQuery("o1", TermQuery("body", "telescope"))
        val qAll = MonitorQuery("a1", MatchAllDocsQuery)

        // Multipass filters out partial phrase matches while TermFilteredPresearcher keeps them as candidates
        // when the highest-weight term ("superconducting") is present in the document.
        val docPartial = Document.of(TextField("body", "superconducting calibration only"))
        Monitor(presearcher = TermFilteredPresearcher()).use { singlePass ->
            singlePass.register(qPhrase, qOther, qAll)
            val res = singlePass.match(docPartial, QueryMatch.SIMPLE_MATCHER)
            assertEquals(1, res.matchCount)
            assertEquals(2, res.queriesRun) // p1 and a1 run; o1 filtered out
        }

        Monitor(presearcher = MultipassTermFilteredPresearcher(passes = 2)).use { multiPass ->
            multiPass.register(qPhrase, qOther, qAll)
            val res = multiPass.match(docPartial, QueryMatch.SIMPLE_MATCHER)
            assertEquals(1, res.matchCount)
            assertEquals(1, res.queriesRun) // p1 pruned by pass 2; only a1 runs
        }

        // filterFields isolates queries by metadata
        Monitor(
            presearcher = TermFilteredPresearcher(
                customQueryHandlers = listOf(RegexpQueryHandler()),
                filterFields = setOf("lang"),
            ),
        ).use { filteredMonitor ->
            filteredMonitor.register(
                MonitorQuery("en_re", RegexpQuery("body", "quant.*"), metadata = mapOf("lang" to "en")),
                MonitorQuery("fr_re", RegexpQuery("body", "quant.*"), metadata = mapOf("lang" to "fr")),
                MonitorQuery("nometa", TermQuery("body", "quantum")),
            )

            val enDoc = Document.of(
                StringField("lang", "en", stored = true),
                TextField("body", "quantum simulation"),
            )
            val enMatches = filteredMonitor.match(enDoc, QueryMatch.SIMPLE_MATCHER)
            assertEquals(1, enMatches.matchCount)
            assertNotNull(enMatches.matches("en_re"))
            assertNull(enMatches.matches("fr_re"))
            assertNull(enMatches.matches("nometa"))

            // Non-matching prefix regex should be pruned completely
            val nonMatchEn = Document.of(
                StringField("lang", "en", stored = true),
                TextField("body", "classical mechanics"),
            )
            val pruned = filteredMonitor.match(nonMatchEn, QueryMatch.SIMPLE_MATCHER)
            assertEquals(0, pruned.queriesRun)

            // Heterogeneous batch on a filter field throws IllegalArgumentException
            val frDoc = Document.of(
                StringField("lang", "fr", stored = true),
                TextField("body", "quantique"),
            )
            assertFailsWith<IllegalArgumentException> {
                filteredMonitor.match(listOf(enDoc, frDoc), QueryMatch.SIMPLE_MATCHER)
            }
        }

        Monitor().use { m ->
            assertFailsWith<IllegalArgumentException> {
                m.match(emptyList(), QueryMatch.SIMPLE_MATCHER)
            }
        }
    }
}
