---
name: com-oddlyclever-kucene-suggest
description: >-
  Autocomplete and search suggestions in Kotlin Multiplatform: suggest
  completions as the user types (type-ahead, search-as-you-type), rank them by
  popularity or weight, tolerate typos in the prefix (fuzzy autocomplete),
  match words in the middle of a phrase (infix suggestions), predict the next
  word, and offer "did you mean" spelling corrections. Use instead of
  hand-rolling prefix tries, autocomplete ranking or spell checkers. Ports
  Apache Lucene®'s suggest module: AnalyzingSuggester, FuzzySuggester,
  AnalyzingInfixSuggester, BlendedInfixSuggester, FreeTextSuggester, WFST and
  TST lookups, and the SpellChecker.
license: Apache-2.0
metadata:
  version: "0.0.1-SNAPSHOT"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene suggest

## What it solves

Search boxes that complete what you are typing, forgive a typo, and suggest the spelling you meant. You build a suggester from weighted entries (or from an index's terms), then look up completions for a prefix.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

```kotlin
val suggester = AnalyzingSuggester()
suggester.build(listOf(SuggestEntry("application", 50), SuggestEntry("apply", 30), SuggestEntry("apple", 10)))
val results = suggester.lookup("app", 3)      // highest weight first: application, apply, apple
results.map { it.key to it.weight }
```

`FuzzySuggester` accepts a mistyped prefix, `AnalyzingInfixSuggester` and `BlendedInfixSuggester` match words anywhere in the suggestion, `FreeTextSuggester` predicts the next word from n-grams, and `SpellChecker` gives "did you mean" corrections.

## Invariants and traps

**Build before you look up.** `AnalyzingSuggester.lookup` returns an empty list until `build` has been called, and each `build` replaces the previous entries rather than adding to them.

**Duplicate keys keep the highest weight** in `AnalyzingSuggester`. Adding the same surface form twice does not sum the weights.

**An empty prefix returns no suggestions** from `AnalyzingSuggester`, not the most popular entries. `lookup` also requires a count above zero, and throws `IllegalArgumentException` for `0`.

## What moved, and what it used to be called

This is the first release. Entries are `SuggestEntry(key, weight)` and lookups return results with `key` and `weight`. Lucene's `InputIterator` (including `InputIterator.InputIteratorWrapper`), `Lookup.LookupPriorityQueue`, pull-based `SuggestStopFilter`, `DocumentDictionary.DocumentInputIterator`, `AnalyzingInfixSuggester` incremental updates/commits/refreshes/`BooleanQuery` context filtering, `FreeTextSuggester` Lucene 10.6 wire-compatible `store`/`load`, and `CompletionQuery` as a full `Query` (`createWeight`, `rewrite`, `visit`, `SuggestField.wrapTokenStream`/`tokenStream`, `CompletionTokenStream.toAutomaton`) also exist for ported code.

## What it is not for

It does not do full-text search over documents. Use `com.oddlyclever:kucene-core` for that.
