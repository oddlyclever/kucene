package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MultiPhraseQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.TextField
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StoredField as LuceneStoredField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.queryparser.classic.MultiFieldQueryParser as LuceneMultiFieldQueryParser
import org.apache.lucene.queryparser.classic.QueryParserBase as LuceneQueryParserBase
import org.apache.lucene.queryparser.simple.SimpleQueryParser as LuceneSimpleQueryParser
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.BoostQuery as LuceneBoostQuery
import org.apache.lucene.search.FuzzyQuery as LuceneFuzzyQuery
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.MatchNoDocsQuery as LuceneMatchNoDocsQuery
import org.apache.lucene.search.MultiPhraseQuery as LuceneMultiPhraseQuery
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.PrefixQuery as LucenePrefixQuery
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.RegexpQuery as LuceneRegexpQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.TermRangeQuery as LuceneTermRangeQuery
import org.apache.lucene.search.WildcardQuery as LuceneWildcardQuery
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneMultiFieldAndSimpleQueryParserParityTest {
    private val corpus: List<Document> = listOf(
        Document.of(
            StringField("id", "doc-1"),
            TextField("title", "Kotlin Search Engine", stored = true),
            TextField("body", "socket timeout on retry during handshake", stored = true),
            TextField("tags", "kotlin search reliability", stored = true),
        ),
        Document.of(
            StringField("id", "doc-2"),
            TextField("title", "Healthcheck Timeout", stored = true),
            TextField("body", "socket read timeout healthcheck failed", stored = true),
            TextField("tags", "monitoring network", stored = true),
        ),
        Document.of(
            StringField("id", "doc-3"),
            TextField("title", "Authentication Service", stored = true),
            TextField("body", "authentication token expired after reconnect", stored = true),
            TextField("tags", "auth security", stored = true),
        ),
        Document.of(
            StringField("id", "doc-4"),
            TextField("title", "Proxy Authorisation", stored = true),
            TextField("body", "authorisation header missing on retry", stored = true),
            TextField("tags", "proxy-retry headers", stored = true),
        ),
        Document.of(
            StringField("id", "doc-5"),
            TextField("title", "Cache Diagnostics", stored = true),
            TextField("body", "healthy cache hit ratio", stored = true),
            TextField("tags", "cache metrics", stored = true),
        ),
    )

    @Test
    fun multiFieldQueryParserMatchesLucene106StructureAndSearchResults() {
        val fields = listOf("title", "body", "tags")
        val boosts = mapOf("title" to 3.0f, "body" to 1.0f, "tags" to 2.0f)

        val queries = listOf(
            "timeout",
            "kotlin search",
            "+socket -healthcheck",
            "\"socket timeout\"~1",
            "\"socket read\"",
            "proxy-retry",
            "title:search OR body:missing",
            "sock*",
            "t?meout",
            "timout~1",
            "[cache TO search}",
            "/time.*/",
            "(auth* OR cache) AND NOT healthcheck",
        )

        withBothIndexes { kucene, searcher ->
            val lAnalyzer = LuceneStandardAnalyzer()
            lAnalyzer.use { la ->
                val lDefault = LuceneMultiFieldQueryParser(fields.toTypedArray(), la)
                val kDefault = MultiFieldQueryParser(fields, StandardAnalyzer)
                assertPairMatches(queries, lDefault::parse, kDefault::parse, kucene, searcher, "MFQP(default)")

                val lBoostedAnd = LuceneMultiFieldQueryParser(fields.toTypedArray(), la, boosts).apply {
                    defaultOperator = LuceneQueryParserBase.AND_OPERATOR
                }
                val kBoostedAnd = MultiFieldQueryParser(
                    fields = fields,
                    analyzer = StandardAnalyzer,
                    boosts = boosts,
                    defaultOperator = DefaultOperator.And,
                )
                assertPairMatches(queries, lBoostedAnd::parse, kBoostedAnd::parse, kucene, searcher, "MFQP(boost+AND)")

                // Static parse overloads
                val s1L = LuceneMultiFieldQueryParser.parse(arrayOf("search", "timeout"), arrayOf("title", "body"), la)
                val s1K = MultiFieldQueryParser.parse(listOf("search", "timeout"), listOf("title", "body"), StandardAnalyzer)
                assertQueryAndHitsEqual(s1L, s1K, kucene, searcher, "MFQP.parse(queries, fields)")

                val lFlags = arrayOf(
                    LuceneBooleanClause.Occur.SHOULD,
                    LuceneBooleanClause.Occur.MUST,
                    LuceneBooleanClause.Occur.MUST_NOT,
                )
                val kFlags = listOf(Occur.Should, Occur.Must, Occur.MustNot)

                val s2L = LuceneMultiFieldQueryParser.parse("timeout", fields.toTypedArray(), lFlags, la)
                val s2K = MultiFieldQueryParser.parse("timeout", fields, kFlags, StandardAnalyzer)
                assertQueryAndHitsEqual(s2L, s2K, kucene, searcher, "MFQP.parse(query, fields, flags)")

                val s3L = LuceneMultiFieldQueryParser.parse(
                    arrayOf("kotlin", "socket", "expired"),
                    fields.toTypedArray(),
                    lFlags,
                    la,
                )
                val s3K = MultiFieldQueryParser.parse(
                    listOf("kotlin", "socket", "expired"),
                    fields,
                    kFlags,
                    StandardAnalyzer,
                )
                assertQueryAndHitsEqual(s3L, s3K, kucene, searcher, "MFQP.parse(queries, fields, flags)")
            }
        }
    }

    @Test
    fun simpleQueryParserMatchesLucene106StructureAndSearchResults() {
        val weights = mapOf("title" to 3.0f, "body" to 1.0f, "tags" to 2.0f)
        val inputs = listOf(
            "",
            "   ",
            "*",
            "timeout",
            "socket timeout",
            "socket+timeout",
            "kotlin|healthcheck+timeout",
            "-healthcheck+socket",
            "--timeout",
            "\"socket timeout\"",
            "\"socket timeout\"~2",
            "auth*",
            "timout~1",
            "timout~",
            "kotlin + (socket | cache)",
            "foo\\+bar foo\\-bar foo\\* foo\\*bar \\-timeout",
            "(unclosed group",
            "\"unclosed phrase",
            "title foo)) bar",
            "+ - | \"\"",
        )

        withBothIndexes { kucene, searcher ->
            val lAnalyzer = LuceneStandardAnalyzer()
            lAnalyzer.use { la ->
                val lSingle = LuceneSimpleQueryParser(la, "body")
                val kSingle = SimpleQueryParser(StandardAnalyzer, "body")
                assertPairMatches(inputs, lSingle::parse, kSingle::parse, kucene, searcher, "SimpleQP(single)")

                val lWeightedMust = LuceneSimpleQueryParser(la, weights).apply {
                    defaultOperator = LuceneBooleanClause.Occur.MUST
                }
                val kWeightedMust = SimpleQueryParser(
                    analyzer = StandardAnalyzer,
                    weights = weights,
                    defaultOperator = Occur.Must,
                )
                assertPairMatches(inputs, lWeightedMust::parse, kWeightedMust::parse, kucene, searcher, "SimpleQP(weighted+MUST)")

                val maskedFlags = SimpleQueryParser.AND_OPERATOR or
                    SimpleQueryParser.OR_OPERATOR or
                    SimpleQueryParser.WHITESPACE_OPERATOR
                val lMasked = LuceneSimpleQueryParser(la, weights, maskedFlags)
                val kMasked = SimpleQueryParser(StandardAnalyzer, weights, maskedFlags)
                assertPairMatches(inputs, lMasked::parse, kMasked::parse, kucene, searcher, "SimpleQP(masked)")
            }
        }
    }

    private fun assertPairMatches(
        inputs: List<String>,
        parseLucene: (String) -> LuceneQuery,
        parseKucene: (String) -> Query,
        kucene: InMemoryIndex,
        searcher: IndexSearcher,
        label: String,
    ) {
        for (input in inputs) {
            assertQueryAndHitsEqual(parseLucene(input), parseKucene(input), kucene, searcher, "$label <$input>")
        }
    }

    private fun assertQueryAndHitsEqual(
        lQuery: LuceneQuery,
        kQuery: Query,
        kucene: InMemoryIndex,
        searcher: IndexSearcher,
        label: String,
    ) {
        assertEquals(
            describeLuceneQuery(lQuery),
            describeKuceneQuery(kQuery),
            "Structure mismatch for $label",
        )
        val stored = searcher.storedFields()
        val kIds = kucene.search(kQuery, topN = 10).scoreDocs.map { kucene.document(it.docId).get("id")!! }
        val lIds = searcher.search(lQuery, 10).scoreDocs.map { stored.document(it.doc).get("id")!! }
        assertEquals(lIds.toSet(), kIds.toSet(), "Hit set mismatch for $label")
        assertEquals(lIds, kIds, "Hit ordering mismatch for $label")
    }

    private fun withBothIndexes(block: (InMemoryIndex, IndexSearcher) -> Unit) {
        val kucene = InMemoryIndex()
        corpus.forEach { kucene.addDocument(it) }
        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { analyzer ->
                IndexWriter(dir, IndexWriterConfig(analyzer)).use { writer ->
                    for (doc in corpus) {
                        val lDoc = LuceneDocument()
                        for (field in doc.fields) {
                            when (field) {
                                is TextField -> lDoc.add(
                                    LuceneTextField(
                                        field.name,
                                        field.value,
                                        if (field.stored) LuceneField.Store.YES else LuceneField.Store.NO,
                                    ),
                                )
                                is StringField -> lDoc.add(
                                    LuceneStringField(
                                        field.name,
                                        field.value,
                                        if (field.stored) LuceneField.Store.YES else LuceneField.Store.NO,
                                    ),
                                )
                                is StoredField -> lDoc.add(LuceneStoredField(field.name, field.value))
                                else -> Unit
                            }
                        }
                        writer.addDocument(lDoc)
                    }
                    writer.commit()
                }
                DirectoryReader.open(dir).use { reader ->
                    block(kucene, IndexSearcher(reader))
                }
            }
        }
    }

    private fun describeKuceneQuery(q: Query): String = when (q) {
        MatchAllDocsQuery -> "MatchAll"
        is TermQuery -> "Term(${q.field}:${q.term})"
        is PrefixQuery -> "Prefix(${q.field}:${q.prefix})"
        is WildcardQuery -> "Wildcard(${q.field}:${q.pattern})"
        is FuzzyQuery -> "Fuzzy(${q.field}:${q.term}~${q.maxEdits})"
        is RegexpQuery -> "Regexp(${q.field}:${q.pattern})"
        is TermRangeQuery -> {
            val lo = q.lowerTerm ?: "*"
            val hi = q.upperTerm ?: "*"
            val open = if (q.includeLower) "[" else "{"
            val close = if (q.includeUpper) "]" else "}"
            "Range(${q.field}:$open$lo TO $hi$close)"
        }
        is PhraseQuery -> "Phrase(${q.field}:[${q.terms.zip(q.positions).joinToString(",") { "${it.first}@${it.second}" }}]~${q.slop})"
        is MultiPhraseQuery -> "MultiPhrase(${q.field}:${q.termArrays.zip(q.positions)}~${q.slop})"
        is BoostQuery -> "Boost(${describeKuceneQuery(q.query)},${q.boost})"
        is BooleanQuery -> if (q.clauses.isEmpty()) {
            "Empty"
        } else {
            val cls = q.clauses.joinToString(",") { c ->
                val o = when (c.occur) {
                    Occur.Must -> "MUST"
                    Occur.Should -> "SHOULD"
                    Occur.MustNot -> "MUST_NOT"
                    Occur.Filter -> "FILTER"
                }
                "$o:${describeKuceneQuery(c.query)}"
            }
            "Boolean([$cls])"
        }
        else -> q.toString()
    }

    private fun describeLuceneQuery(q: LuceneQuery): String = when (q) {
        is LuceneMatchAllDocsQuery -> "MatchAll"
        is LuceneMatchNoDocsQuery -> "Empty"
        is LuceneTermQuery -> "Term(${q.term.field()}:${q.term.text()})"
        is LucenePrefixQuery -> "Prefix(${q.prefix.field()}:${q.prefix.text()})"
        is LuceneWildcardQuery -> "Wildcard(${q.term.field()}:${q.term.text()})"
        is LuceneFuzzyQuery -> "Fuzzy(${q.term.field()}:${q.term.text()}~${q.maxEdits})"
        is LuceneRegexpQuery -> "Regexp(${q.regexp.field()}:${q.regexp.text()})"
        is LuceneTermRangeQuery -> {
            val lo = q.lowerTerm?.utf8ToString() ?: "*"
            val hi = q.upperTerm?.utf8ToString() ?: "*"
            val open = if (q.includesLower()) "[" else "{"
            val close = if (q.includesUpper()) "]" else "}"
            "Range(${q.field}:$open$lo TO $hi$close)"
        }
        is LucenePhraseQuery -> {
            val pairs = q.terms.mapIndexed { idx, t -> "${t.text()}@${q.positions[idx]}" }.joinToString(",")
            "Phrase(${q.field}:[$pairs]~${q.slop})"
        }
        is LuceneMultiPhraseQuery -> {
            val arrays = q.termArrays.mapIndexed { idx, arr -> arr.map { it.text() } to q.positions[idx] }
            "MultiPhrase(${q.termArrays.firstOrNull()?.firstOrNull()?.field()}:$arrays~${q.slop})"
        }
        is LuceneBoostQuery -> "Boost(${describeLuceneQuery(q.query)},${q.boost})"
        is LuceneBooleanQuery -> if (q.clauses().isEmpty()) {
            "Empty"
        } else {
            val cls = q.clauses().joinToString(",") { c ->
                val o = when (c.occur) {
                    LuceneBooleanClause.Occur.MUST -> "MUST"
                    LuceneBooleanClause.Occur.SHOULD -> "SHOULD"
                    LuceneBooleanClause.Occur.MUST_NOT -> "MUST_NOT"
                    LuceneBooleanClause.Occur.FILTER -> "FILTER"
                }
                "$o:${describeLuceneQuery(c.query)}"
            }
            "Boolean([$cls])"
        }
        else -> q.toString()
    }
}
