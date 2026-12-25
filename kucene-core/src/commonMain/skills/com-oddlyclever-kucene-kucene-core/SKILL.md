---
name: com-oddlyclever-kucene-kucene-core
description: >-
  Add full-text search to a Kotlin or Kotlin Multiplatform app: index documents,
  search them by keyword with relevance ranking (BM25), and get the top hits, on
  JVM, Android, iOS, macOS, Linux, Windows, JavaScript and WebAssembly. Use
  instead of hand-rolling an inverted index, keyword matching, fuzzy or
  typo-tolerant search, phrase search, boolean AND/OR/NOT queries, prefix or
  wildcard search, numeric or date range filters, sorting and paging search
  results, faceted counts, grouping, parent/child joins, nearest-vector queries
  or saved-search alerts (matching new documents against stored queries). A
  Kotlin port of Apache Lucene®'s search API with an in-memory index; reading or
  writing Lucene index files on disk is
  com.oddlyclever.kucene:kucene-compat-lucene10, and language-specific analyzers
  are com.oddlyclever.kucene:kucene-analysis.
license: Apache-2.0
metadata:
  version: "0.1.1"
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

**Build queries as data.** Queries are immutable values. Start from `TermQuery(field, term)`; there are queries for phrases with slop, prefixes, wildcards, typos (`FuzzyQuery`), numeric ranges and existing fields, and `BooleanQuery` combines them:

```kotlin
val query = BooleanQuery.of(
    BooleanClause(TermQuery("body", "brown"), Occur.Must),
    BooleanClause(PhraseQuery("body", listOf("lazy", "dog")), Occur.Should),
    BooleanClause(TermQuery("body", "cat"), Occur.MustNot),
)
val sorted = index.search(query, topN = 20, sort = Sort.of(SortField.Numeric("price"), SortField.Score()))
```

**Search any index through `IndexSearcher`.** `IndexSearcher(reader)` searches an `IndexReader`: `index.asReader()` for the in-memory index, or a reader over Lucene index files from `com.oddlyclever.kucene:kucene-compat-lucene10`. It is where counting without fetching, explaining a score, paging with `searchAfter`, custom collectors, another `Similarity` and query timeouts live.

For parsing a user's query string ("brown AND fox", `title:kotlin`), use `QueryParser` from `com.oddlyclever.kucene:kucene-queryparser`.

**Beyond a list of hits.** To count results per category, describe the dimensions with `FacetsConfig` and collect with `FacetsCollector`; `DrillDownQuery` and `DrillSideways` narrow by a chosen category. To collapse results by a field, start from `GroupingSearch`. To search parents by their children, index each parent after its children as one block and use `ToParentBlockJoinQuery`. To be told which stored queries match a new document, register them with `Monitor`.

**Write your own query type as in Lucene.** Implement `Query` and override `createWeight(searcher, scoreMode, boost)` to return a `Weight` whose `scorerSupplier(context)` gives a `Scorer` per segment; override `rewrite` if it simplifies into other queries and `visit` if it holds terms or child queries. Get a child query's weight with `searcher.createWeight(child, scoreMode, boost)`. Your query nests inside `BooleanQuery`, `BoostQuery` and the rest, and built-in queries nest inside yours.

## Invariants and traps

**Query terms are not analyzed.** `TermQuery("body", "Brown")` finds nothing, because `StandardAnalyzer` lowercased "Brown" to "brown" when the document was indexed. Lowercase (or otherwise analyze) the term yourself, or let `QueryParser` do it. The symptom is a query that returns zero hits for a word you can see in the document.

**`TextField` is not stored by default; `StringField` is.** `TextField(name, value)` has `stored = false`, so `index.document(id).get("body")` returns `null`. Pass `stored = true`, or add a separate `StoredField`.

**Documents and most fields are mutable, and an index copies what you add.** As in Lucene, you can change a field with `setStringValue`, `setLongValue` and similar and add the same document again; documents already in the index keep their values. `InMemoryIndex.document(id)` returns a copy too, so changing it does not change the index.

**`StringField` is one exact, case-sensitive term.** It is not tokenized or lowercased: `StringField("id", "ABC-1")` matches only `TermQuery("id", "ABC-1")`.

**This module's `StandardAnalyzer` is not Lucene's `StandardAnalyzer`.** It is a small object that splits on anything that is not a letter or digit and lowercases. It splits `don't` and `3.14` into two tokens. For Lucene's UAX#29 tokenizer use `UnicodeStandardAnalyzer` from `com.oddlyclever.kucene:kucene-analysis`, and use the same analyzer when indexing and when querying.

**`InMemoryIndex` is not thread-safe.** Synchronize concurrent `addDocument` and `search` calls yourself.

**Doc ids are positions, not your ids.** `ScoreDoc.docId` is the index's internal 0-based id. Store your own key in a `StringField` and read it back with `document(docId).get(...)`.

**Sorting and range queries need the right field type.** `SortField.Numeric("price")` reads `NumericDocValuesField("price", ...)`, and `LongRangeQuery` reads `LongPointField` or `IntPointField` values. Sorting on a field indexed only as text does not sort by its value. Add both field types under one name to filter and sort by it.

**Queries have a clause limit.** `IndexSearcher.maxClauseCount` (global, 1024 by default) caps clauses as in Lucene. Building a `BooleanQuery` with more clauses throws `IndexSearcher.TooManyClauses`, and searching a query whose nested clauses add up to more throws `IndexSearcher.TooManyNestedClauses`. Raise the limit deliberately rather than catching the exception, because a query that large is slow.

## What moved, and what it used to be called

This is the first published release, so nothing has moved within Kucene. The shape an agent will guess is Apache Lucene's Java API, and Kucene differs from it:

- Lucene `new TermQuery(new Term("body", "brown"))` is Kucene `TermQuery("body", "brown")`. Queries take plain strings, not `Term` or `BytesRef`, and binary values are `ByteArray`.
- Lucene `BooleanQuery.Builder().add(q, BooleanClause.Occur.MUST).build()` is Kucene `BooleanQuery.of(BooleanClause(q, Occur.Must))`, or `BooleanQuery(clauses, minimumNumberShouldMatch = n)`. `Occur` members are `Must`, `Filter`, `Should` and `MustNot`, not upper case.
- `Sort(new SortField("price", SortField.Type.LONG))` is `Sort.of(SortField.Numeric("price"))`. `SortField` is a sealed set of classes, one per kind of sort.
- `IndexSearcher.search(query, n, sort)` returning `TopFieldDocs` is `searchFieldDocs(query, n, sort)`, and paging a sorted search with `searchAfter(FieldDoc, ...)` is `searchAfterFieldDocs`.
- Lucene `ScoreDoc.doc` is Kucene `ScoreDoc.docId`; the score is a `Float` in both. `TopDocs.totalHits` is an `Int`, with `totalHitsRelation` beside it, not a `TotalHits` object.
- A `Field` with a `FieldType` is a typed field class: `TextField`, `StringField`, `LongPointField`, `NumericDocValuesField` and so on.
- Options Lucene sets with setters on queries are constructor parameters.
- An `Analyzer` returns a list of tokens from `tokenize(fieldName, text)`; there is no `createComponents` to override.
- For an in-memory index, `InMemoryIndex.addDocument` and `InMemoryIndex.document(id)` replace `IndexWriter` and `searcher.storedFields().document(id)`. `IndexWriter` itself, for indexes on disk, is in `com.oddlyclever.kucene:kucene-compat-lucene10`.

`com.oddlyclever.kucene:kucene-lucene-api` has Lucene-named aliases (`Term`, `BytesRef`, `SortField.Type`, `IOContext`) for code being ported.

## What it is not for

It is a search library, not a search server: there is no network API or clustering. It does not persist the in-memory index by itself; durable indexes come from the Lucene or native format modules. A search runs on the calling thread: Lucene's executor-based search slicing is not available.
