---
name: com-oddlyclever-kucene-highlighter
description: >-
  Show why a search result matched: highlight the matching words in a document
  (<b>brown</b> fox), find the matched spans with character offsets and line
  numbers, and pick the best snippets or excerpts to show under each search
  result. Use instead of hand-rolling search-term highlighting,
  keyword-in-context excerpts, text snippets or match markup in Kotlin
  Multiplatform. Works with Kucene queries, including phrases, prefixes and
  boolean NOT, and ports Apache Lucene®'s unified, classic, fast-vector and
  match highlighters.
license: Apache-2.0
metadata:
  version: "0.0.1-SNAPSHOT"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene highlighter

## What it solves

After a search, users want to see where their words appear. This module takes a document's text and the query, then returns the text with matches wrapped in tags, the exact matched spans (offsets and 1-based line numbers), or the best short fragments to display as a result snippet.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

```kotlin
val highlighter = Highlighter(analyzer = analyzer, preTag = "<b>", postTag = "</b>", fragmentSize = 100)
val html: String = highlighter.highlight("body", text, query)       // whole text with matches tagged
val spans = highlighter.findSpans("body", text, query)               // MatchedSpan list: term, offsets, lineNumber
val snippets = highlighter.bestFragments("body", text, query, 3)    // ranked HighlightFragments
```

Lucene's `UnifiedHighlighter` (`UnifiedHighlighter.builder(searcher, analyzer)` and `UnifiedHighlighter.builderWithoutSearcher(analyzer)`), the classic `ClassicHighlighter` with scorers (`QueryScorer`, `QueryTermScorer`) and formatters, and `FastVectorHighlighter` (`ScoreOrderFragmentsBuilder` with `ScoreComparator`) are also available for code that follows Lucene's APIs.

## Invariants and traps

**Pass the analyzer the field was indexed with.** Spans are found by re-analyzing the text, so a different analyzer gives misaligned or missing highlights.

**`MustNot` clauses are never highlighted.** A word that appears only in an excluded clause stays plain.

**`highlight` returns the original text unchanged when nothing matches,** not an empty string, so the absence of tags is the only sign of no match.

**Tags are inserted verbatim and the text is not escaped.** If you render the result as HTML, escape the document text yourself first.

## What moved, and what it used to be called

This is the first release. The simple entry point is `com.oddlyclever.kucene.highlighter.Highlighter(analyzer, preTag, postTag, fragmentSize)` with `highlight`, `findSpans` and `bestFragments`. That is not Lucene's `Highlighter(formatter, scorer)` plus `getBestFragments(tokenStream, ...)` pattern, although that pattern also exists here for ported code.

## What it is not for

It does not search. Run the query with `com.oddlyclever:kucene-core` and highlight only the hits you display.
