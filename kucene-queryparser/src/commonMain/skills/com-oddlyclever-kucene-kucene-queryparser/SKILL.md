---
name: com-oddlyclever-kucene-kucene-queryparser
description: >-
  Turn a search box string into a search query in Kotlin Multiplatform: parse
  what users type, such as brown fox, "exact phrase", title:kotlin, +must
  -exclude, AND/OR/NOT, wildcards (auth*), fuzzy (roam~), ranges ([10 TO 20]),
  boosts (^2) and parentheses, into Kucene queries. Use instead of hand-writing
  a query language parser or splitting the search string yourself. Ports Apache
  Lucene®'s query parsers: classic QueryParser and MultiFieldQueryParser,
  simple, complex-phrase, surround, XML and the flexible StandardQueryParser.
license: Apache-2.0
metadata:
  version: "0.1.1"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene query parser

## What it solves

Users type queries as text. This module parses Lucene's familiar query syntax (terms, `field:value`, quoted phrases with `~slop`, `+`/`-`, `AND`/`OR`/`NOT`, wildcards, fuzzy terms, ranges, boosts, parentheses, escapes) into `Query` objects from `com.oddlyclever.kucene:kucene-core`, analyzing each term with the analyzer you give it.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

```kotlin
val parser = QueryParser(
    defaultField = "body",
    analyzer = analyzer,                       // the analyzer the field was indexed with
    defaultOperator = DefaultOperator.Or,      // or DefaultOperator.And
)
val query = parser.parse("level:ERROR AND \"socket timeout\"~2 -healthcheck")
val hits = index.search(query, topN = 10)
```

`fieldAnalyzers = mapOf("level" to keywordAnalyzer)` gives individual fields their own analyzer, for example to keep an exact-match field unlowercased. `MultiFieldQueryParser` searches several fields at once, and `SimpleQueryParser` accepts a forgiving syntax that never fails on user input.

## Invariants and traps

**Parse errors throw `QueryParseException`, an `IllegalArgumentException`.** It is unchecked, so nothing forces you to catch it. Empty input, a dangling operator, or a query whose words are all removed by the analyzer (for example only stop words) all throw. Catch it around user input, or use `SimpleQueryParser`.

**Leading wildcards are refused by default.** `*eout` and `?ocket` throw `QueryParseException`, as in Lucene, because they have to scan every term. Set `parser.allowLeadingWildcard = true` to accept them.

**Terms are not split on whitespace before analysis by default.** As in Lucene, `splitOnWhitespace` is `false`, so `socket timeout` is analyzed as one text. That lets multi-word synonyms apply. Setting `autoGeneratePhraseQueries = true` while `splitOnWhitespace` is `false` throws `IllegalArgumentException`, so set `splitOnWhitespace = true` first.

**Very large queries fail.** A query with more than `IndexSearcher.maxClauseCount` clauses (1024 by default) throws `QueryParseException` ("too many boolean clauses"), as Lucene's parser does.

**Pass the indexing analyzer.** Without it, the parser uses core's `StandardAnalyzer`. If the field was indexed with a stemming analyzer, unstemmed query terms will not match.

**Wildcard, prefix and range terms are not analyzed, only lowercased,** as in Lucene. `Run*` becomes `run*`, but it is not stemmed.

**Date ranges need a date resolution.** Set `dateResolution` (or `setDateResolution(field, resolution)` on `QueryParser`, `dateResolutionMap` on `StandardQueryParser`) and range bounds written as dates in the parser's `locale` short format (`[1/2/2002 TO 2/28/2002]` in `en-US`, `[02.01.2002 TO 28.02.2002]` in `de-DE`) become `DateTools` strings at that resolution, the inclusive upper bound running to the end of its day in `timeZone`, exactly as Lucene does. `locale` defaults to the current one, as in Lucene, or to `en-US` in a Web Worker or Node, where the platform reports none, so set it explicitly (`localeFor("en-US")!!`, from `io.github.aughtone.types.locale`) when queries come from somewhere other than the device user. Index the field with `DateTools.timeToString` at the same resolution. Without a resolution, bounds stay as typed.

## What moved, and what it used to be called

This is the first published release. The classic parser is `com.oddlyclever.kucene.queryparser.QueryParser`. Its constructor takes the default field, the analyzer and a `DefaultOperator` (`Or`/`And`), not Lucene's `QueryParser.Operator.AND` set through `setDefaultOperator`. Failures throw the unchecked `QueryParseException`, not Lucene's checked `ParseException`. The Lucene-shaped `ParseException` class also exists in the `classic` package for code that ports Lucene's grammar directly.

## What it is not for

It parses queries. It does not execute them; that is `IndexSearcher` and `InMemoryIndex` in `com.oddlyclever.kucene:kucene-core`.
