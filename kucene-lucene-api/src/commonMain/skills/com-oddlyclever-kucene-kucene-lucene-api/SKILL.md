---
name: com-oddlyclever-kucene-kucene-lucene-api
description: >-
  Port Apache Lucene® code to Kotlin Multiplatform with fewer edits:
  Lucene-named aliases (Term, BytesRef, TermQuery(Term), PrefixQuery(Term),
  WildcardQuery(Term), SortField.Type, Sort, IOContext) over Kucene's own types.
  Use when translating Java Lucene search or indexing code to Kucene, when
  Lucene-style calls do not compile against Kucene, or to find the Kucene
  equivalent of a Lucene class or method. New code that is not a port uses
  com.oddlyclever.kucene:kucene-core directly.
license: Apache-2.0
metadata:
  version: "0.1.0"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene Lucene aliases

## What it solves

Kucene matches Lucene 10.6's behaviour but shapes a few APIs the Kotlin way: terms are `String`s instead of `BytesRef`, `SortField` is a sealed set of classes, directories take no `IOContext`, and fields are typed classes without `FieldType`. This module adds Lucene-named aliases for the first three, so ported code reads as it did. Each alias builds the Kucene type that does the same job (`TermQuery(Term)` gives `com.oddlyclever.kucene.TermQuery(field, text)`), so the results are the same.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

Import the alias in place of Lucene's class:

```kotlin
import com.oddlyclever.kucene.lucene.Sort
import com.oddlyclever.kucene.lucene.SortField
import com.oddlyclever.kucene.lucene.Term
import com.oddlyclever.kucene.lucene.TermQuery

val hits = searcher.searchFieldDocs(TermQuery(Term("color", "red")), 10, Sort(SortField("price", SortField.Type.LONG, true)))
```

For a writer, `term.toWriterTerm()` gives the `Term` that `IndexWriter` in `com.oddlyclever.kucene:kucene-compat-lucene10` takes.

## Invariants and traps

**`SortField.Type` covers SCORE, DOC, STRING, LONG, INT and DOUBLE only.** For sorted-numeric, float, distance or custom sorts, construct the Kucene `SortField` variant directly.

**`IOContext` is accepted and ignored.** Passing `READONCE` changes nothing.

**There is no alias for `Field` with a `FieldType`.** Construct the matching Kucene field: `TextField`, `StringField`, `LongPointField`, `NumericDocValuesField` and so on.

## What moved, and what it used to be called

This is the first published release. These Lucene APIs have another name or place in Kucene, with or without this module:

| Lucene | Kucene |
| --- | --- |
| `DirectoryReader.open`, `openIfChanged`, `listCommits` | The same names, imported from `com.oddlyclever.kucene.compat.lucene10` |
| `new ReaderManager(writer)`, `new SearcherManager(writer, factory)` | `ReaderManager(writer)`, `SearcherManager(writer, ...)` from `com.oddlyclever.kucene.compat.lucene10` |
| `IndexSearcher.search(query, n, sort)` returning `TopFieldDocs` | `searchFieldDocs(query, n, sort)`, or `search(query, n, sort, doDocScores)` for Lucene's `NaN` scores |
| `IndexSearcher.searchAfter(FieldDoc, query, n, sort)` | `searchAfterFieldDocs(after, query, n, sort)` |
| `new BooleanQuery.Builder().add(q, occur).setMinimumNumberShouldMatch(n).build()` | `BooleanQuery(listOf(BooleanClause(q, occur)), minimumNumberShouldMatch = n)` |
| Setters on queries and searches | The matching constructor parameter |
| `Analyzer.createComponents`, `TokenStream.incrementToken` | `Analyzer.tokenize(fieldName, text)`, which returns a list of tokens |

## What it is not for

The aliases translate types only; they do not change behaviour, and they add nothing Kucene's own API cannot do. Some of Lucene has no Kucene equivalent to translate to: executor-based search slicing, Panama vectorization, `Path`-based directories beyond the JVM, `ServiceLoader` lookups and the S2 prefix tree.
