---
name: com-oddlyclever-kucene-kucene-suggest
description: >-
  Autocomplete and search suggestions in Kotlin Multiplatform: suggest
  completions as the user types (type-ahead, search-as-you-type), rank them by
  popularity or weight, tolerate typos in the prefix (fuzzy autocomplete), match
  words in the middle of a phrase (infix suggestions), predict the next word,
  and offer "did you mean" spelling corrections. Use instead of hand-rolling
  prefix tries, autocomplete ranking or spell checkers. Ports Apache Lucene®'s
  suggest module: AnalyzingSuggester, FuzzySuggester, AnalyzingInfixSuggester,
  BlendedInfixSuggester, FreeTextSuggester, WFST and TST lookups, and the
  SpellChecker.
license: Apache-2.0
metadata:
  version: "0.1.0"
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

Start from `AnalyzingSuggester`, and change it when the need does:

- The user may mistype the prefix: `FuzzySuggester`.
- The typed word may be in the middle of the suggestion ("york" finds "New York"): `AnalyzingInfixSuggester`, or `BlendedInfixSuggester` to rank earlier matches higher. It can also add entries after building and filter by context.
- Predict the next word from the text so far: `FreeTextSuggester`.
- Offer "did you mean": `DirectSpellChecker` takes candidates straight from a search index's terms, and `SpellChecker` from a word list it indexes itself.

## Invariants and traps

**Build before you look up.** `AnalyzingSuggester.lookup` returns an empty list until `build` has been called, and each `build` replaces the previous entries rather than adding to them.

**Duplicate keys keep the highest weight** in `AnalyzingSuggester`. Adding the same surface form twice does not sum the weights.

**Weights must not be negative, and `AnalyzingSuggester` accepts them only up to `Int.MAX_VALUE`,** although `SuggestEntry` takes a `Long`. Scale large counts down first.

**An empty prefix returns no suggestions** from `AnalyzingSuggester`, not the most popular entries. `lookup` also requires a count above zero, and throws `IllegalArgumentException` for `0`.

## What moved, and what it used to be called

This is the first published release. The shape an agent will guess is `org.apache.lucene.search.suggest`: there, a suggester takes a directory and a temporary-file prefix and is built from an `InputIterator`. Here the constructor takes only the analyzer and options, and `build` takes a list of `SuggestEntry(term, weight)`. Lookups return `LookupResult`s with `key` and `weight`. Lucene's `InputIterator` and dictionary classes exist too, for ported code.

## What it is not for

It does not do full-text search over documents. Use `com.oddlyclever.kucene:kucene-core` for that.
