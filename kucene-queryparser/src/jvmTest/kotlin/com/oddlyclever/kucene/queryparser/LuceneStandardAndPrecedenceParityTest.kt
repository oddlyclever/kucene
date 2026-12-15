package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.DoublePointField
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LongPointField
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.DoublePoint as LuceneDoublePoint
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.LongPoint as LuceneLongPoint
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.queryparser.flexible.precedence.PrecedenceQueryParser as LucenePrecedenceQueryParser
import org.apache.lucene.queryparser.flexible.standard.StandardQueryParser as LuceneStandardQueryParser
import org.apache.lucene.queryparser.flexible.standard.config.PointsConfig as LucenePointsConfig
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler.Operator as LuceneOperator
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import java.text.NumberFormat
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneStandardAndPrecedenceParityTest {

    private data class DocRec(
        val id: String,
        val title: String,
        val body: String,
        val price: Long,
        val rating: Double,
    )

    private val docs = listOf(
        DocRec("0", "kotlin search engine", "fast inverted index with bm25 scoring", 25L, 4.5),
        DocRec("1", "java lucene guide", "inverted index and interval search", 50L, 4.8),
        DocRec("2", "kotlin coroutines", "async streams and channels guide", 10L, 3.2),
        DocRec("3", "search ui design", "fast autocomplete and highlighter guide", 75L, 4.0),
        DocRec("4", "rust systems book", "memory safety and zero cost abstractions", 40L, 4.9),
    )

    @Test
    fun standardAndPrecedenceParsersMatchLuceneSearchResultsAndScores() {
        val kIndex = InMemoryIndex(StandardAnalyzer)
        for (d in docs) {
            kIndex.addDocument(
                Document.of(
                    StringField("id", d.id),
                    TextField("title", d.title),
                    TextField("body", d.body),
                    LongPointField("price", d.price),
                    DoublePointField("rating", d.rating),
                ),
            )
        }
        val kSearcher = IndexSearcher(kIndex.asReader())

        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { lAnalyzer ->
                IndexWriter(dir, IndexWriterConfig(lAnalyzer)).use { w ->
                    for (d in docs) {
                        w.addDocument(
                            LuceneDocument().apply {
                                add(LuceneStringField("id", d.id, LuceneField.Store.YES))
                                add(LuceneTextField("title", d.title, LuceneField.Store.NO))
                                add(LuceneTextField("body", d.body, LuceneField.Store.NO))
                                add(LuceneLongPoint("price", d.price))
                                add(LuceneDoublePoint("rating", d.rating))
                            },
                        )
                    }
                    w.commit()
                }

                DirectoryReader.open(dir).use { lr ->
                    val ls = LuceneIndexSearcher(lr)
                    val nf = NumberFormat.getInstance(Locale.ROOT)
                    val lPoints = mapOf(
                        "price" to LucenePointsConfig(nf, java.lang.Long::class.javaObjectType),
                        "rating" to LucenePointsConfig(nf, java.lang.Double::class.javaObjectType),
                    )
                    val kPoints = mapOf(
                        "price" to PointsConfig(PointsType.Long),
                        "rating" to PointsConfig(PointsType.Double),
                    )

                    fun configureParsers(op: DefaultOperator, lOp: LuceneOperator): Pair<List<Pair<StandardQueryParser, LuceneStandardQueryParser>>, Unit> {
                        val kStd = StandardQueryParser(StandardAnalyzer).apply {
                            defaultOperator = op
                            pointsConfigMap = kPoints
                            multiFields = listOf("title", "body")
                            fieldsBoost = mapOf("title" to 2.0f)
                            phraseSlop = 1
                        }
                        val lStd = LuceneStandardQueryParser(lAnalyzer).apply {
                            defaultOperator = lOp
                            pointsConfigMap = lPoints
                            setMultiFields(arrayOf("title", "body"))
                            fieldsBoost = mapOf("title" to 2.0f)
                            phraseSlop = 1
                        }
                        val kPrec = PrecedenceQueryParser(StandardAnalyzer).apply {
                            defaultOperator = op
                            pointsConfigMap = kPoints
                            multiFields = listOf("title", "body")
                            fieldsBoost = mapOf("title" to 2.0f)
                            phraseSlop = 1
                        }
                        val lPrec = LucenePrecedenceQueryParser(lAnalyzer).apply {
                            defaultOperator = lOp
                            pointsConfigMap = lPoints
                            setMultiFields(arrayOf("title", "body"))
                            fieldsBoost = mapOf("title" to 2.0f)
                            phraseSlop = 1
                        }
                        return listOf(kStd to lStd, kPrec to lPrec) to Unit
                    }

                    val queries = listOf(
                        "kotlin AND fast OR java AND interval",
                        "title:kotlin OR body:index guide",
                        "title:search AND NOT body:autocomplete",
                        "body:inverted OR NOT title:kotlin AND body:guide",
                        "price:[10 TO 50}",
                        "price>25 AND rating>=4.5",
                        "price:25",
                        "(fast index autocomplete)@2",
                        "kotlin",
                        "\"inverted index\"~1",
                        "body:fn:maxgaps(2 fn:ordered(inverted search))",
                        "body:fn:unordered(index guide)",
                        "body:fn:atLeast(2 index interval fast)",
                    )

                    for ((op, lOp) in listOf(DefaultOperator.Or to LuceneOperator.OR, DefaultOperator.And to LuceneOperator.AND)) {
                        val (pairs, _) = configureParsers(op, lOp)
                        for ((idx, pair) in pairs.withIndex()) {
                            val kind = if (idx == 0) "Standard($op)" else "Precedence($op)"
                            for (qStr in queries) {
                                val kq = pair.first.parse(qStr, null)
                                val lq = pair.second.parse(qStr, null)
                                val kTop = kSearcher.search(kq, 10)
                                val lTop = ls.search(lq, 10)

                                assertEquals(lTop.totalHits.value().toInt(), kTop.totalHits, "$kind [$qStr] totalHits")
                                assertEquals(lTop.scoreDocs.size, kTop.scoreDocs.size, "$kind [$qStr] count")
                                for (i in kTop.scoreDocs.indices) {
                                    assertEquals(lTop.scoreDocs[i].doc, kTop.scoreDocs[i].docId, "$kind [$qStr] doc[$i]")
                                    assertEquals(lTop.scoreDocs[i].score.toDouble(), kTop.scoreDocs[i].score.toDouble(), 1e-5, "$kind [$qStr] score[$i]")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
