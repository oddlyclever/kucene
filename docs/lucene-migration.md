# Porting code from Apache Lucene

Kucene matches Lucene 10.6's behaviour (the same index files, hits, scores and errors, checked by differential tests) but not every one of its signatures. Where Kucene's API is shaped differently, this page names the Lucene API and what replaces it. The decision and the list of what Kucene cannot do are in [ADR-0017](knowledge/decisions/ADR-0017-kotlin-api-shapes-with-lucene-behaviour.md); Lucene API left out on purpose is in [ADR-0007](knowledge/decisions/ADR-0007-lucene-api-left-out.md).

`com.oddlyclever.kucene:kucene-lucene-api` (package `com.oddlyclever.kucene.lucene`) adds Lucene-named aliases for the four shape differences, so ported code needs fewer edits. Import them in place of Lucene's classes.

## The four shape differences

| Lucene | Kucene | Alias in `kucene-lucene-api` |
| --- | --- | --- |
| `BytesRef` terms and values | `String` (terms) and `ByteArray` (binary values) | `BytesRef`, with `utf8ToString()` |
| `new Term(field, text)` | Queries take `field, text` strings; the writer takes `compat.lucene10.Term` | `Term(field, text)`, `Term(field, BytesRef)`, `term.toWriterTerm()` |
| `new TermQuery(term)`, `new PrefixQuery(term)`, `new WildcardQuery(term)` | `TermQuery(field, text)`, `PrefixQuery(field, prefix)`, `WildcardQuery(field, pattern)` | `TermQuery(Term)`, `PrefixQuery(Term)`, `WildcardQuery(Term)` |
| `new SortField(field, SortField.Type.LONG, reverse)` | `SortField.Numeric(field, reverse)`; `.Score()`, `.Doc()`, `.StringField(...)`, `.DoubleField(...)`, `.SortedNumeric(...)` | `SortField(field, SortField.Type.X, reverse)` for SCORE, DOC, STRING, LONG, INT, DOUBLE; `SortField.FIELD_SCORE`, `FIELD_DOC` |
| `new Sort(fields...)`, `Sort.RELEVANCE`, `Sort.INDEXORDER` | `Sort(listOf(...))`, `Sort.RELEVANCE`, `Sort.INDEXORDER` | `Sort(fields...)`, `Sort.RELEVANCE`, `Sort.INDEXORDER` |
| `dir.openInput(name, IOContext)`, `dir.createOutput(name, IOContext)` | `dir.openInput(name)`, `dir.createOutput(name)` | `IOContext.DEFAULT` / `READONCE` and `openInput(name, context)` / `createOutput(name, context)`; the context is ignored |
| `Field` + `FieldType`, `IndexableField.tokenStream`, `numericValue()` | Typed field classes (`TextField`, `StringField`, `LongPointField`, `NumericDocValuesField`, ...) with typed value properties | none: construct the matching Kucene field |

## Renamed or relocated entry points

| Lucene | Kucene |
| --- | --- |
| `DirectoryReader.open(Directory / IndexCommit / IndexWriter)`, `openIfChanged`, `listCommits` | Same names, from `com.oddlyclever.kucene.compat.lucene10` (extensions on `DirectoryReader`); they return `Lucene10DirectoryReader` |
| `new ReaderManager(writer)`, `new SearcherManager(writer, factory)` | `ReaderManager(writer)`, `SearcherManager(writer, ...)` from `com.oddlyclever.kucene.compat.lucene10` |
| `IndexSearcher.search(query, n, sort)` returning `TopFieldDocs` | `searchFieldDocs(query, n, sort)`, or `search(query, n, sort, doDocScores)` for Lucene's `NaN` scores |
| `IndexSearcher.searchAfter(FieldDoc, query, n, sort)` | `searchAfterFieldDocs(after, query, n, sort)`, or `searchAfter(after, query, n, sort, doDocScores)` |
| `IndexWriterConfig.setIndexDeletionPolicy(policy)` | Same; with `Lucene10IndexWriter` directly, `Lucene10IndexWriterConfig(deletionPolicy = ...)` |
| `IndexWriterConfig.setRAMBufferSizeMB`, `setMaxBufferedDocs` | Same; `Lucene10IndexWriterConfig(ramBufferSizeMB = ..., maxBufferedDocs = ...)` (ADR-0016) |
| `IndexWriter.addDocument(Iterable<IndexableField>)` | `addDocument(Document)` with core fields, or `addDocument(Lucene10Document)` (ADR-0008) |
| `BooleanQuery.Builder().add(q, occur).setMinimumNumberShouldMatch(n).build()` | `BooleanQuery(listOf(BooleanClause(q, occur)), minimumNumberShouldMatch = n)` |
| Mutating setters on queries and searches (`CommonTermsQuery.add`, `GroupingSearch.setIgnoreDocsWithoutGroupField`, ...) | The matching constructor parameter |
| `Analyzer.createComponents` / `TokenStream.incrementToken` | Kucene analyzers return token lists (ADR-0007 category 3) |

## What has no Kucene equivalent

See ADR-0017's "What Kucene cannot do, or does not do yet" for the full list: executor-based search slicing, Panama vectorization, Lucene's exact RAM flush points, the S2 prefix tree, and the merge-policy and similarity features still open.
