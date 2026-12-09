package com.oddlyclever.kucene

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.TokenStream as LuceneTokenStream
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BoostAttribute as LuceneBoostAttribute
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.QueryBuilder as LuceneQueryBuilder
import org.apache.lucene.util.graph.GraphTokenStreamFiniteStrings as LuceneGraphTokenStreamFiniteStrings

class LuceneQueryBuilderParityTest {

    private data class SpecToken(val term: String, val posInc: Int, val posLen: Int = 1, val boost: Float = 1.0f)

    private class SpecLuceneTokenStream(private val items: List<SpecToken>) : LuceneTokenStream() {
        private val termAtt = addAttribute(CharTermAttribute::class.java)
        private val posIncAtt = addAttribute(PositionIncrementAttribute::class.java)
        private val posLenAtt = addAttribute(PositionLengthAttribute::class.java)
        private val boostAtt = addAttribute(LuceneBoostAttribute::class.java)
        private var idx = -1

        override fun incrementToken(): Boolean {
            idx++
            if (idx >= items.size) return false
            clearAttributes()
            val cur = items[idx]
            termAtt.append(cur.term)
            posIncAtt.positionIncrement = cur.posInc
            posLenAtt.positionLength = cur.posLen
            boostAtt.boost = cur.boost
            return true
        }

        override fun reset() {
            super.reset()
            idx = -1
        }
    }

    private fun toKuceneGraphTokens(items: List<SpecToken>): List<GraphToken> {
        var pos = -1
        return items.map { s ->
            pos += s.posInc
            GraphToken(
                token = Token(s.term, pos, 0, s.term.length, s.posLen),
                positionIncrement = s.posInc,
                positionLength = s.posLen,
                boost = s.boost,
            )
        }
    }

    @Test
    fun graphFiniteStringsAndQueryBuilderSearchMatchLucene106() {
        val docs = listOf(
            "d0" to "welcome to new york city downtown",
            "d1" to "welcome to ny city subway",
            "d2" to "welcome to york new city experimental",
            "d3" to "chicago pizza welcome",
            "d4" to "new york subway downtown nyc",
        )

        val kIndex = InMemoryIndex()
        docs.forEach { (id, body) ->
            kIndex.addDocument(Document.of(StringField("id", id, stored = true), TextField("body", body, stored = true)))
        }

        val dir = ByteBuffersDirectory()
        LuceneStandardAnalyzer().use { lStd ->
            IndexWriter(dir, IndexWriterConfig(lStd)).use { writer ->
                for ((id, body) in docs) {
                    val lDoc = LuceneDocument()
                    lDoc.add(LuceneStringField("id", id, LuceneField.Store.YES))
                    lDoc.add(LuceneTextField("body", body, LuceneField.Store.YES))
                    writer.addDocument(lDoc)
                }
                writer.commit()
            }
        }

        DirectoryReader.open(dir).use { lReader ->
            kIndex.asReader().use { kr ->
                val kSearcher = IndexSearcher(kr)
                val lSearcher = LuceneIndexSearcher(lReader)
                val sf = lSearcher.storedFields()

                // 1. StandardAnalyzer QueryBuilder parity (boolean SHOULD/MUST, minShouldMatch, phrase)
                val kQb = QueryBuilder(StandardAnalyzer)
                val lStd = LuceneStandardAnalyzer()
                val lQb = LuceneQueryBuilder(lStd)

                fun assertSearchParity(name: String, kq: Query?, lq: LuceneQuery?) {
                    val lHits = lSearcher.search(lq, 10)
                    val kHits = kSearcher.search(kq!!, 10)
                    val lById = lHits.scoreDocs.associate { sf.document(it.doc).get("id")!! to it.score.toDouble() }
                    assertEquals(lById.keys, kHits.scoreDocs.map { kSearcher.storedDocument(it.docId).get("id")!! }.toSet(), "hits/$name")
                    for (hit in kHits.scoreDocs) {
                        val id = kSearcher.storedDocument(hit.docId).get("id")!!
                        assertTrue(abs(lById.getValue(id) - hit.score) < 1e-5, "score/$name/$id: l=${lById[id]} k=${hit.score}")
                    }
                }

                assertSearchParity(
                    "boolShould",
                    kQb.createBooleanQuery("body", "new york downtown", Occur.Should),
                    lQb.createBooleanQuery("body", "new york downtown", LuceneBooleanClause.Occur.SHOULD),
                )
                assertSearchParity(
                    "boolMust",
                    kQb.createBooleanQuery("body", "new york", Occur.Must),
                    lQb.createBooleanQuery("body", "new york", LuceneBooleanClause.Occur.MUST),
                )
                assertSearchParity(
                    "minShouldMatch",
                    kQb.createMinShouldMatchQuery("body", "welcome ny subway chicago", 0.5f),
                    lQb.createMinShouldMatchQuery("body", "welcome ny subway chicago", 0.5f),
                )
                assertSearchParity(
                    "phrase",
                    kQb.createPhraseQuery("body", "new york city", 0),
                    lQb.createPhraseQuery("body", "new york city", 0),
                )

                // 2. GraphTokenStreamFiniteStrings & Graph QueryBuilder parity
                val graphSpec = listOf(
                    SpecToken("welcome", 1, 1),
                    SpecToken("to", 1, 1),
                    SpecToken("ny", 1, 2),
                    SpecToken("new", 0, 1),
                    SpecToken("york", 1, 1),
                    SpecToken("city", 1, 1),
                )
                val kGraph = GraphTokenStreamFiniteStrings(toKuceneGraphTokens(graphSpec))
                val lGraph = LuceneGraphTokenStreamFiniteStrings(SpecLuceneTokenStream(graphSpec))
                assertContentEquals(lGraph.articulationPoints(), kGraph.articulationPoints())

                val kPaths = kGraph.getFiniteStrings().asSequence().map { list -> list.map { it.term } }.toSet()
                val lPaths = HashSet<List<String>>()
                val lIt = lGraph.getFiniteStrings()
                while (lIt.hasNext()) {
                    val ts = lIt.next()
                    val tAtt = ts.getAttribute(CharTermAttribute::class.java)
                    ts.reset()
                    val terms = ArrayList<String>()
                    while (ts.incrementToken()) terms.add(tAtt.toString())
                    ts.end()
                    ts.close()
                    lPaths.add(terms)
                }
                assertEquals(lPaths, kPaths)

                // Drive graph spec directly via Kucene createFieldQuery and Lucene QueryBuilder
                val lgQb = LuceneQueryBuilder(
                    object : LuceneAnalyzer() {
                        override fun createComponents(fieldName: String) =
                            TokenStreamComponents(
                                object : org.apache.lucene.analysis.Tokenizer() {
                                    override fun incrementToken() = false
                                },
                                SpecLuceneTokenStream(graphSpec),
                            )
                    },
                )
                val kgTokens = toKuceneGraphTokens(graphSpec)

                assertSearchParity(
                    "graphBoolMust",
                    kQb.createFieldQuery(kgTokens, Occur.Must, "body", quoted = false, phraseSlop = 0),
                    lgQb.createBooleanQuery("body", "ignored", LuceneBooleanClause.Occur.MUST),
                )
                kQb.autoGenerateMultiTermSynonymsPhraseQuery = true
                lgQb.autoGenerateMultiTermSynonymsPhraseQuery = true
                assertSearchParity(
                    "graphBoolPhraseSynonyms",
                    kQb.createFieldQuery(kgTokens, Occur.Must, "body", quoted = false, phraseSlop = 0),
                    lgQb.createBooleanQuery("body", "ignored", LuceneBooleanClause.Occur.MUST),
                )
                assertSearchParity(
                    "graphPhrase",
                    kQb.createFieldQuery(kgTokens, Occur.Must, "body", quoted = true, phraseSlop = 0),
                    lgQb.createPhraseQuery("body", "ignored", 0),
                )
                lStd.close()
            }
        }
        dir.close()
    }
}
