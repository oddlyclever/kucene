---
name: com-oddlyclever-kucene-lucene-api
description: >-
  Port Apache Lucene® code to Kotlin Multiplatform with fewer edits: Lucene-named
  aliases (Term, BytesRef, TermQuery(Term), SortField.Type, Sort, IOContext) over
  Kucene's own types. Use when translating Java Lucene search or indexing code to
  Kucene, or when an agent writes Lucene-style calls and needs the Kucene
  equivalent of a Lucene class or method.
license: Apache-2.0
metadata:
  version: "0.0.1-SNAPSHOT"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene Lucene aliases

## What it solves

Kucene matches Lucene 10.6's behaviour but shapes a few APIs the Kotlin way: terms are `String`s instead of `BytesRef`, `SortField` is a sealed set of classes, directories take no `IOContext`, and fields are typed classes without `FieldType` (ADR-0017). This module adds Lucene-named aliases for those, so ported code reads as it did:

```kotlin
import com.oddlyclever.kucene.lucene.Sort
import com.oddlyclever.kucene.lucene.SortField
import com.oddlyclever.kucene.lucene.Term
import com.oddlyclever.kucene.lucene.TermQuery

val hits = searcher.searchFieldDocs(TermQuery(Term("color", "red")), 10, Sort(SortField("price", SortField.Type.LONG, true)))
```

Each alias builds the Kucene type that does the same job (`TermQuery(Term)` gives `com.oddlyclever.kucene.TermQuery(field, text)`), so results are Kucene's and Lucene's alike.

## Which Lucene API each replaces

`docs/lucene-migration.md` in the repository lists every Lucene API whose Kucene counterpart has another name or shape, and ADR-0017 lists what Kucene cannot do. Highlights:

- `IndexSearcher.search(query, n, sort)` returning `TopFieldDocs` is `searchFieldDocs(query, n, sort)`; `search(query, n, sort, doDocScores)` gives Lucene's `NaN` scores.
- `DirectoryReader.open` / `openIfChanged` / `listCommits`, `ReaderManager(writer)` and `SearcherManager(writer)` come from `com.oddlyclever.kucene.compat.lucene10`.
- `BooleanQuery.Builder` becomes `BooleanQuery(listOf(BooleanClause(...)), minimumNumberShouldMatch = n)`.

## Invariants and traps

- `SortField.Type` covers SCORE, DOC, STRING, LONG, INT and DOUBLE; for sorted-numeric, float, distance or custom sorts, construct the Kucene `SortField` variant directly.
- `IOContext` is accepted and ignored.
- The aliases translate types only; they do not change behaviour, and they add nothing Kucene's own API cannot do.
