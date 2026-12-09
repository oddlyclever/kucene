package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.DoublePointField
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IntPointField
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.queryparser.flexible.core.QueryParserHelper
import com.oddlyclever.kucene.queryparser.flexible.core.parser.EscapeQuerySyntax
import com.oddlyclever.kucene.queryparser.flexible.precedence.processors.PrecedenceQueryNodeProcessorPipeline
import com.oddlyclever.kucene.queryparser.flexible.standard.builders.StandardQueryTreeBuilder
import com.oddlyclever.kucene.queryparser.flexible.standard.config.StandardQueryConfigHandler
import com.oddlyclever.kucene.queryparser.flexible.standard.config.StandardQueryConfigHandler.ConfigurationKeys
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.After
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.AnalyzedText
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.AtLeast
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Before
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.ContainedBy
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Containing
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Extend
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.FuzzyTerm
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.MaxGaps
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.MaxWidth
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.NonOverlapping
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.NotContainedBy
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.NotContaining
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.NotWithin
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Or
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Ordered
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Overlapping
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Phrase
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Unordered
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.UnorderedNoOverlaps
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Wildcard
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Within
import com.oddlyclever.kucene.queryparser.flexible.standard.parser.EscapeQuerySyntaxImpl
import com.oddlyclever.kucene.queryparser.flexible.standard.parser.StandardSyntaxParser
import com.oddlyclever.kucene.queryparser.flexible.standard.parser.StandardSyntaxParserConstants
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.StandardQueryNodeProcessorPipeline
import org.apache.lucene.analysis.core.WhitespaceAnalyzer as LuceneWhitespaceAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.DoublePoint as LuceneDoublePoint
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.IntPoint as LuceneIntPoint
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.queryparser.flexible.core.parser.EscapeQuerySyntax as LuceneEscapeQuerySyntax
import org.apache.lucene.queryparser.flexible.precedence.PrecedenceQueryParser as LucenePrecedenceQueryParser
import org.apache.lucene.queryparser.flexible.standard.StandardQueryParser as LuceneStandardQueryParser
import org.apache.lucene.queryparser.flexible.standard.config.PointsConfig as LucenePointsConfig
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.After as LAfter
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.AnalyzedText as LAnalyzedText
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.AtLeast as LAtLeast
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Before as LBefore
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.ContainedBy as LContainedBy
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Containing as LContaining
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Extend as LExtend
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.FuzzyTerm as LFuzzyTerm
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.MaxGaps as LMaxGaps
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.MaxWidth as LMaxWidth
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.NonOverlapping as LNonOverlapping
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.NotContainedBy as LNotContainedBy
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.NotContaining as LNotContaining
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.NotWithin as LNotWithin
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Or as LOr
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Ordered as LOrdered
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Overlapping as LOverlapping
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Phrase as LPhrase
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Unordered as LUnordered
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.UnorderedNoOverlaps as LUnorderedNoOverlaps
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Wildcard as LWildcard
import org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Within as LWithin
import org.apache.lucene.queryparser.flexible.standard.parser.EscapeQuerySyntaxImpl as LuceneEscapeQuerySyntaxImpl
import org.apache.lucene.queryparser.flexible.standard.parser.StandardSyntaxParserConstants as LuceneStandardSyntaxParserConstants
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import java.text.NumberFormat
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneFlexibleStandardAndPrecedenceParityTest {

    @Test
    fun escapeIntervalFnAndConstantsMatchLucene106() {
        val kEsc = EscapeQuerySyntaxImpl()
        val lEsc = LuceneEscapeQuerySyntaxImpl()
        val inputs = listOf("a:b+c", "+lead", "-lead", "AND", "OR", "hello \"world\"", "wild*card?")
        for (input in inputs) {
            assertEquals(
                lEsc.escape(input, Locale.ROOT, LuceneEscapeQuerySyntax.Type.NORMAL).toString(),
                kEsc.escape(input, EscapeQuerySyntax.Type.NORMAL).toString(),
            )
            assertEquals(
                lEsc.escape(input, Locale.ROOT, LuceneEscapeQuerySyntax.Type.STRING).toString(),
                kEsc.escape(input, EscapeQuerySyntax.Type.STRING).toString(),
            )
        }
        assertEquals(
            LuceneEscapeQuerySyntaxImpl.discardEscapeChar("x\\:y\\u0042z").toString(),
            EscapeQuerySyntaxImpl.discardEscapeChar("x\\:y\\u0042z").toString(),
        )

        // All 22 intervalfn classes toString() exact parity
        val ka = AnalyzedText("alpha")
        val kb = AnalyzedText("beta gamma")
        val kc = AnalyzedText("delta")
        val la = LAnalyzedText("alpha")
        val lb = LAnalyzedText("beta gamma")
        val lc = LAnalyzedText("delta")
        val pairs = listOf(
            After(ka, kc).toString() to LAfter(la, lc).toString(),
            ka.toString() to la.toString(),
            kb.toString() to lb.toString(),
            AtLeast(2, listOf(ka, kc)).toString() to LAtLeast(2, listOf(la, lc)).toString(),
            Before(ka, kc).toString() to LBefore(la, lc).toString(),
            ContainedBy(ka, kc).toString() to LContainedBy(la, lc).toString(),
            Containing(ka, kc).toString() to LContaining(la, lc).toString(),
            Extend(ka, 1, 2).toString() to LExtend(la, 1, 2).toString(),
            FuzzyTerm("alpha", 1, 20).toString() to LFuzzyTerm("alpha", 1, 20).toString(),
            MaxGaps(2, ka).toString() to LMaxGaps(2, la).toString(),
            MaxWidth(5, ka).toString() to LMaxWidth(5, la).toString(),
            NonOverlapping(ka, kc).toString() to LNonOverlapping(la, lc).toString(),
            NotContainedBy(ka, kc).toString() to LNotContainedBy(la, lc).toString(),
            NotContaining(ka, kc).toString() to LNotContaining(la, lc).toString(),
            NotWithin(ka, 2, kc).toString() to LNotWithin(la, 2, lc).toString(),
            Or(listOf(ka, kc)).toString() to LOr(listOf(la, lc)).toString(),
            Ordered(listOf(ka, kc)).toString() to LOrdered(listOf(la, lc)).toString(),
            Overlapping(ka, kc).toString() to LOverlapping(la, lc).toString(),
            Phrase(listOf(ka, kc)).toString() to LPhrase(listOf(la, lc)).toString(),
            Unordered(listOf(ka, kc)).toString() to LUnordered(listOf(la, lc)).toString(),
            UnorderedNoOverlaps(ka, kc).toString() to LUnorderedNoOverlaps(la, lc).toString(),
            Wildcard("al*", 0).toString() to LWildcard("al*", 0).toString(),
            Wildcard("al*", 16).toString() to LWildcard("al*", 16).toString(),
            Within(ka, 3, kc).toString() to LWithin(la, 3, lc).toString(),
        )
        for ((actual, expected) in pairs) {
            assertEquals(expected, actual)
        }

        // Parser constants parity
        assertEquals(LuceneStandardSyntaxParserConstants.EOF, StandardSyntaxParserConstants.EOF)
        assertEquals(LuceneStandardSyntaxParserConstants.AND, StandardSyntaxParserConstants.AND)
        assertEquals(LuceneStandardSyntaxParserConstants.OR, StandardSyntaxParserConstants.OR)
        assertEquals(LuceneStandardSyntaxParserConstants.NOT, StandardSyntaxParserConstants.NOT)
        assertEquals(LuceneStandardSyntaxParserConstants.FN_PREFIX, StandardSyntaxParserConstants.FN_PREFIX)
        assertEquals(LuceneStandardSyntaxParserConstants.TERM, StandardSyntaxParserConstants.TERM)
        assertEquals(LuceneStandardSyntaxParserConstants.REGEXPTERM, StandardSyntaxParserConstants.REGEXPTERM)
        assertEquals(LuceneStandardSyntaxParserConstants.RANGE_GOOP, StandardSyntaxParserConstants.RANGE_GOOP)
        assertEquals(LuceneStandardSyntaxParserConstants.DEFAULT, StandardSyntaxParserConstants.DEFAULT)
    }

    @Test
    fun flexibleStandardAndPrecedencePipelinesMatchLucene106SearchResults() {
        val docs = listOf(
            Triple("1", "quick brown fox jumps over lazy dog", 2024 to 9.5),
            Triple("2", "quick red fox sleeps beside happy cat", 2020 to 4.2),
            Triple("3", "slow blue turtle hides under green leaf", 2018 to 7.1),
            Triple("4", "alpha beta gamma delta", 2022 to 1.0),
        )

        // Kucene index
        val kIndex = InMemoryIndex(StandardAnalyzer)
        for ((id, text, nums) in docs) {
            kIndex.addDocument(
                Document.of(
                    StringField("id", id),
                    TextField("body", text),
                    IntPointField("year", nums.first),
                    DoublePointField("rating", nums.second),
                ),
            )
        }

        // Lucene index (use WhitespaceAnalyzer for lowercase tokens to match StandardAnalyzer token splitting on plain words)
        val dir = ByteBuffersDirectory()
        val lAnalyzer = LuceneWhitespaceAnalyzer()
        IndexWriter(dir, IndexWriterConfig(lAnalyzer)).use { writer ->
            for ((id, text, nums) in docs) {
                writer.addDocument(
                    LuceneDocument().apply {
                        add(LuceneStringField("id", id, LuceneField.Store.YES))
                        add(LuceneTextField("body", text, LuceneField.Store.NO))
                        add(LuceneIntPoint("year", nums.first))
                        add(LuceneDoublePoint("rating", nums.second))
                    },
                )
            }
        }
        val reader = DirectoryReader.open(dir)
        val lSearcher = IndexSearcher(reader)

        val kConfig = StandardQueryConfigHandler().apply {
            set(
                ConfigurationKeys.POINTS_CONFIG_MAP,
                mapOf(
                    "year" to PointsConfig(PointsType.Int),
                    "rating" to PointsConfig(PointsType.Double),
                ),
            )
        }
        val kStdHelper = QueryParserHelper(
            config = kConfig,
            syntaxParser = StandardSyntaxParser(),
            processor = StandardQueryNodeProcessorPipeline(kConfig),
            builder = StandardQueryTreeBuilder(),
        )
        val kPrecHelper = QueryParserHelper(
            config = kConfig,
            syntaxParser = StandardSyntaxParser(),
            processor = PrecedenceQueryNodeProcessorPipeline(kConfig),
            builder = StandardQueryTreeBuilder(),
        )

        val intFmt = NumberFormat.getIntegerInstance(Locale.ROOT)
        val numFmt = NumberFormat.getNumberInstance(Locale.ROOT)
        val lPointsMap = mapOf(
            "year" to LucenePointsConfig(intFmt, Int::class.javaObjectType),
            "rating" to LucenePointsConfig(numFmt, Double::class.javaObjectType),
        )
        val lStdParser = LuceneStandardQueryParser(lAnalyzer).apply { pointsConfigMap = lPointsMap }
        val lPrecParser = LucenePrecedenceQueryParser(lAnalyzer).apply { pointsConfigMap = lPointsMap }

        val queries = listOf(
            "quick AND fox",
            "quick OR turtle",
            "fox -red",
            "\"quick fox\"~2",
            "qu*",
            "*:*",
            "year:[2020 TO 2024]",
            "year>2021",
            "rating:{4.0 TO 9.5]",
            "(quick red turtle)@2",
            "body:fn:ordered(quick fox)",
            "body:fn:within(fox 3 dog)",
            "body:fn:before(alpha delta)",
            "body:fn:after(delta alpha)",
            "body:fn:atLeast(2 quick brown cat)",
            "body:fn:maxgaps(1 fn:ordered(quick fox))",
        )

        for (q in queries) {
            val kQ = kStdHelper.parse(q, "body") as Query
            val lQ = lStdParser.parse(q, "body")
            val kIds = kIndex.search(kQ, 10).scoreDocs.map { kIndex.document(it.docId).get("id") }.toSet()
            val stored = lSearcher.storedFields()
            val lIds = lSearcher.search(lQ, 10).scoreDocs.map { stored.document(it.doc).get("id") }.toSet()
            assertEquals(lIds, kIds, "Standard flexible parity mismatch for query: $q")
        }

        // Precedence comparison: "alpha OR quick AND brown" vs "quick OR brown AND dog"
        for (pq in listOf("alpha OR quick AND brown", "quick OR sleeps AND cat")) {
            val kQ = kPrecHelper.parse(pq, "body") as Query
            val lQ = lPrecParser.parse(pq, "body")
            val kIds = kIndex.search(kQ, 10).scoreDocs.map { kIndex.document(it.docId).get("id") }.toSet()
            val stored = lSearcher.storedFields()
            val lIds = lSearcher.search(lQ, 10).scoreDocs.map { stored.document(it.doc).get("id") }.toSet()
            assertEquals(lIds, kIds, "Precedence flexible parity mismatch for query: $pq")
        }

        reader.close()
        dir.close()
    }
}
