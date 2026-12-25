---
name: com-oddlyclever-kucene-core
description: >-
  Add full-text search to a Kotlin or Kotlin Multiplatform app: index
  documents, search them by keyword with relevance ranking (BM25), and get the
  top hits, on JVM, Android, iOS, macOS, Linux, Windows, JavaScript and
  WebAssembly. Use instead of hand-rolling an inverted index, keyword
  matching, fuzzy or typo-tolerant search, phrase search, boolean AND/OR/NOT
  queries, prefix or wildcard search, numeric range filters, sorting search
  results, faceted counts, grouping or result highlighting offsets. A Kotlin
  port of Apache Lucene®'s search API (queries, IndexSearcher, TopDocs,
  similarities, collectors, facets, grouping, joins) with an in-memory index;
  reading or writing Lucene index files on disk is
  com.oddlyclever.kucene:kucene-compat-lucene10, and language-specific analyzers are
  com.oddlyclever.kucene:kucene-analysis.
license: Apache-2.0
metadata:
  version: "0.1.0"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene core

## What it solves

You have text (notes, products, logs, messages, documents) and want users to search it the way a search engine does: type words, get the most relevant results first, tolerate typos, match phrases, combine conditions with AND/OR/NOT, filter by numbers or dates, sort, and count results by category. This module is that search engine, in pure Kotlin, on every Kotlin Multiplatform target. It mirrors Apache Lucene®'s search model and scoring, and the behaviour that claims Lucene parity is checked against Lucene by differential tests.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

**Index and search in memory.** `InMemoryIndex` analyzes text at `addDocument` time and is searched directly. Document ids are the 0-based order of `addDocument` calls.

```kotlin
val index = InMemoryIndex()                       // StandardAnalyzer, BM25 (k1 = 1.2, b = 0.75)
index.addDocument(Document.of(StringField("id", "1"), TextField("body", "The quick brown fox", stored = true)))
index.addDocument(Document.of(StringField("id", "2"), TextField("body", "A lazy brown dog")))

val hits: TopDocs = index.search(TermQuery("body", "brown"), topN = 10)
for (hit in hits.scoreDocs) {
    val doc = index.document(hit.docId)           // stored fields only
    println("${doc.get("id")} ${hit.score}")      // score is a Float, as in Lucene
}
```

**Build queries as data.** Queries are immutable data classes: `TermQuery(field, term)`, `PhraseQuery(field, terms, slop)`, `PrefixQuery`, `WildcardQuery`, `FuzzyQuery(field, term, maxEdits)`, `LongRangeQuery(field, min, max)`, `MatchAllDocsQuery`, and `BooleanQuery` for combining them:

```kotlin
val query = BooleanQuery.of(
    BooleanClause(TermQuery("body", "brown"), Occur.Must),
    BooleanClause(PhraseQuery("body", listOf("lazy", "dog")), Occur.Should),
    BooleanClause(TermQuery("body", "cat"), Occur.MustNot),
)
val sorted = index.search(query, topN = 20, sort = Sort.of(SortField.Numeric("price"), SortField.Score()))
```

**Search any index through `IndexSearcher`.** `IndexSearcher(reader)` searches an `IndexReader`: `index.asReader()` for the in-memory index, or a reader over Lucene index files from `com.oddlyclever.kucene:kucene-compat-lucene10`. It adds `count`, `explain`, `searchAfter` paging, collectors, a `similarity` parameter and query timeouts.

For parsing a user's query string ("brown AND fox", `title:kotlin`), use `QueryParser` from `com.oddlyclever.kucene:kucene-queryparser`.

**Write your own query type as in Lucene.** Implement `Query` and override `createWeight(searcher, scoreMode, boost)` to return a `Weight` whose `scorerSupplier(context)` gives a `Scorer` per segment; override `rewrite` if it simplifies into other queries and `visit` if it holds terms or child queries. Get a child query's weight with `searcher.createWeight(child, scoreMode, boost)`. Your query nests inside `BooleanQuery`, `BoostQuery` and the rest, and built-in queries nest inside yours.

**Join, group, monitor and facet queries** mirror Lucene's high-level modules in `com.oddlyclever.kucene:kucene-core`: `ToParentBlockJoinQuery`/`ToChildBlockJoinQuery` with `ToParentBlockJoinSortField`, `GroupingSearch` with stateful `GroupSelector.State` collectors and `GroupedFacetResult`, `Monitor` with `MonitorConfiguration`, `CustomQueryHandler.wrapTermStream` and `QueryCacheStats`, and `Facets.getTopDims`, `FacetsConfig.DrillDownTermsIndexing`, `FacetsCollectorManager.search`/`searchAfter` (`MatchingDocs.bits`), `RandomSamplingFacetsCollector.createManager`, and `LongRange`/`DoubleRange.getQuery`. Search utilities also include `BooleanQuery`/`DisjunctionMaxQuery`/`LogOddsFusionQuery` iterators, `PhraseQuery.Builder`, `PrefixQuery`/`WildcardQuery`/`TermRangeQuery`/`FuzzyQuery` automaton helpers, `TermInSetQuery` (`getBytesRefIterator`, `newIndexOrDocValuesQuery`), `FieldExistsQuery.getDocValuesDocIdSetIterator`, `IndexOrDocValuesQuery.getRandomAccessQuery`, `PointInSetQuery.getNumDims`, `KnnFloatVectorQuery`/`KnnByteVectorQuery` `getTargetCopy`, `RescoreTopNQuery.createFullPrecisionRescorerQuery`, `LRUQueryCache.getSkipCacheFactor`/`setSkipCacheFactor`, `SortField.rewrite`, `Sort.rewrite`/`getPrimarySortField`, `TopFieldCollector.isEarlyTerminated`/`populateScores`, `IndexSearcher.getTopReaderContext`/`getDefault*`, `DoubleValuesSource` (`fromField`, `fromScorer`, `rewrite`, `explain`, `toLongValuesSource`, `toSortableLongDoubleValuesSource`), `LongValuesSource` (`needsScores`, `toDoubleValuesSource`, `getSortField`), and `MultiRangeQuery.rewrite`.

## Invariants and traps

**Query terms are not analyzed.** `TermQuery("body", "Brown")` finds nothing, because `StandardAnalyzer` lowercased "Brown" to "brown" when the document was indexed. Lowercase (or otherwise analyze) the term yourself, or let `QueryParser` do it. The symptom is a query that returns zero hits for a word you can see in the document.

**`TextField` is not stored by default; `StringField` is.** `TextField(name, value)` has `stored = false` (`Field.Store.NO`), so `index.document(id).get("body")` returns `null`. Pass `stored = true` (or `Field.Store.YES`), or add a separate `StoredField`. `Document` implements `Iterable<Field>` (`getField`, `getFields`, `getBinaryValue`, `getBinaryValues`), while documents and fields remain immutable (`Document.copy`, or `BinaryDocValuesField.updateBinaryValue` for subclasses, instead of Lucene's `add`/`clear`/`remove*` or `set*Value` mutators). `DocValuesField` companions (`indexedField`, `newSlowExactQuery`, `newSlowRangeQuery`, `newSlowSetQuery`), `LongRange`/`DoubleRange` range queries, and `XYShape` / `ShapeDocValuesField.newGeometryQuery` factories mirror Lucene's static helpers, alongside `Circle` (`LatLonGeometry`), `XYPolygon.verticesToGeoJSON`, and `Tessellator.Triangle` accessors (`getEncodedX`, `getEncodedY`, `isEdgefromPolygon`).

**`StringField` is one exact, case-sensitive term.** It is not tokenized or lowercased: `StringField("id", "ABC-1")` matches only `TermQuery("id", "ABC-1")`.

**This module's `StandardAnalyzer` is not Lucene's `StandardAnalyzer`.** It is a small object that splits on anything that is not a letter or digit and lowercases. It splits `don't` and `3.14` into two tokens. For Lucene's UAX#29 tokenizer use `UnicodeStandardAnalyzer` from `com.oddlyclever.kucene:kucene-analysis`, and use the same analyzer when indexing and when querying.

**`InMemoryIndex` is not thread-safe.** Synchronize concurrent `addDocument` and `search` calls yourself.

**Doc ids are positions, not your ids.** `ScoreDoc.docId` is the index's internal 0-based id. Store your own key in a `StringField` and read it back with `document(docId).get(...)`.

**Sorting and range queries need the right field type.** `SortField.Numeric("price")` reads `NumericDocValuesField("price", ...)`, and `LongRangeQuery` reads `LongPointField` or `IntPointField` values. Sorting on a field indexed only as text does not sort by its value.

**Queries have a clause limit.** `IndexSearcher.maxClauseCount` (global, 1024 by default) caps clauses as in Lucene. Building a `BooleanQuery` with more clauses throws `IndexSearcher.TooManyClauses`, and searching a query whose nested clauses add up to more throws `IndexSearcher.TooManyNestedClauses`. Raise the limit deliberately rather than catching the exception, because a query that large is slow.

## What moved, and what it used to be called

This is the first release (`0.1.0`), so nothing has moved within Kucene. The shape an agent will guess is Apache Lucene's Java API, and Kucene differs from it:

- Lucene `new TermQuery(new Term("body", "brown"))` is Kucene `TermQuery("body", "brown")`. Queries take plain strings, not `Term` or `BytesRef`.
- Lucene `BooleanQuery.Builder().add(q, BooleanClause.Occur.MUST).build()` is Kucene `BooleanQuery.of(BooleanClause(q, Occur.Must))`. `Occur` members are `Must`, `Filter`, `Should` and `MustNot`, not upper case.
- Lucene `ScoreDoc.doc` is Kucene `ScoreDoc.docId`; the score is a `Float` in both. `TopDocs.totalHits` is an `Int`, with `totalHitsRelation` beside it, not a `TotalHits` object.
- Lucene `IndexWriter` with `IndexWriterConfig` and `searcher.storedFields().document(id)` become `InMemoryIndex.addDocument` and `InMemoryIndex.document(id)` here. On-disk Lucene indexes use `Lucene10IndexWriter` and `Lucene10IndexReader` from `com.oddlyclever.kucene:kucene-compat-lucene10`.
- `Sort(new SortField("price", SortField.Type.LONG))` is `Sort.of(SortField.Numeric("price"))`.

## What it is not for

It is a search library, not a search server: there is no network API, clustering or replication. It does not persist the in-memory index by itself; durable indexes come from the Lucene or native format modules.

## Coming from Lucene

Where this module names or shapes an API differently from Apache Lucene, `docs/lucene-migration.md` in the repository names the Lucene class or method each Kucene API replaces, and `com.oddlyclever.kucene:kucene-lucene-api` offers Lucene-named aliases (`Term`, `BytesRef`, `SortField.Type`, `IOContext`). ADR-0017 lists what Kucene cannot do.
