---
name: com-oddlyclever-kucene-analysis
description: >-
  Turn text into search terms in Kotlin Multiplatform: tokenize, lowercase,
  remove stop words and stem words for dozens of languages (English, German,
  French, Spanish, Russian, Arabic, Hindi, Chinese, Japanese, Korean, Polish
  and more), so a search for "running" finds "run". Use instead of
  hand-rolling word splitting, stemming or lemmatization, stop-word lists,
  accent or diacritic folding (ASCII folding), synonyms, n-grams and edge
  n-grams for autocomplete, phonetic matching (Soundex, Metaphone, sounds-like
  search), word decompounding, HTML stripping or Unicode (UAX#29) word
  boundaries. Ports Apache Lucene®'s analysis modules (common, kuromoji, nori,
  smartcn, stempel, morfologik, phonetic), including Lucene's real
  StandardAnalyzer as UnicodeStandardAnalyzer and CustomAnalyzer pipelines
  built by factory name.
license: Apache-2.0
metadata:
  version: "0.1.0"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene analysis

## What it solves

Search only works as well as the terms it indexes. This module turns raw text into those terms the way Apache Lucene® does: language-aware tokenizing, lowercasing, stop words, stemming, accent folding, synonyms, n-grams for autocomplete, and phonetic codes for sounds-like search. Every analyzer implements `com.oddlyclever.kucene.Analyzer` from `com.oddlyclever.kucene:kucene-core`, so it plugs straight into `InMemoryIndex`, `QueryParser` and the highlighters.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

**Use a ready-made language analyzer,** and pass the same one to the index and to the query parser:

```kotlin
val analyzer = EnglishAnalyzer()          // UAX#29 tokenizer, possessives, lowercase, stop words, Porter stemming
val index = InMemoryIndex(analyzer = analyzer)
val parser = QueryParser("body", analyzer)   // com.oddlyclever.kucene:kucene-queryparser
```

`UnicodeStandardAnalyzer` is Lucene's `StandardAnalyzer` pipeline: the UAX#29 tokenizer, lowercasing, and optional stop words. `WhitespaceAnalyzer`, `KeywordAnalyzer` and `SimpleAnalyzer` are objects. `PerFieldAnalyzerWrapper` picks an analyzer per field.

**Compose your own pipeline** with `CustomAnalyzer.builder()`, by instance or by Lucene's factory names (pass a `ResourceLoader` or `FilesystemResourceLoader` so `ResourceLoaderAware` factories run `inform()` automatically). `CustomAnalyzer.normalize(fieldName, text)` runs multi-term normalization across `CharFilterFactory` and `TokenFilterFactory` components, and `Builder.when(...)` registers conditional filters:

```kotlin
val analyzer = CustomAnalyzer.builder()
    .withTokenizer("standard")
    .addTokenFilter("lowercase")
    .addTokenFilter("asciiFolding")
    .build()
```

Every built-in language analyzer exposes `getDefaultStopSet()` on its companion object (`EnglishAnalyzer.getDefaultStopSet()`, `FrenchAnalyzer.getDefaultStopSet()`, `SmartChineseAnalyzer.getDefaultStopSet()`, `JapaneseAnalyzer.getDefaultStopSet()` alongside `JapaneseAnalyzer.getDefaultStopTags()`, and `PolishAnalyzer.getDefaultStopSet()`, while `UkrainianMorfologikAnalyzer.getDefaultStopwords()` provides the Ukrainian stop set). `StemmerOverrideFilter.StemmerOverrideMap` and `Builder` build shared stemmer override tables, `ConcatenateGraphFilter.toAutomaton(tokens)` converts output tokens into an automaton, `KoMorphData.Morpheme` represents Korean compound sub-morphemes, and `InMemoryJaDictionary` / `InMemoryKoDictionary` expose `getFST()` with `setGraphvizFormatter(...)` on both tokenizers. `AbstractAnalysisFactory` (`getClassArg`, `isExplicitLuceneMatchVersion`, `setExplicitLuceneMatchVersion`, `requireChar`), `CharFilterFactory` / `TokenizerFactory` / `TokenFilterFactory` (`forName`, `lookupClass`, `availableCharFilters`/`availableTokenizers`/`availableTokenFilters`, `findSPIName`, `reload*`), `AnalysisSPILoader.findSPIName`, and `StopFilter(CharArraySet)` / `StopFilter.makeStopSet` provide SPI factory lookup and stop-set helpers.

## Invariants and traps

**Index and query with the same analyzer.** If documents are stemmed with `EnglishAnalyzer` but queries are built from raw words, "running" never matches the indexed "run". The symptom is zero hits for a word that is plainly in the text.

**`StandardAnalyzer` in `com.oddlyclever.kucene:kucene-core` is not Lucene's.** For Lucene-identical tokens, use `UnicodeStandardAnalyzer` from this module.

**Japanese and Korean need a dictionary you supply.** `JapaneseAnalyzer` and `KoreanAnalyzer` take a tokenizer built from a dictionary, because Kucene does not bundle the IPADIC or mecab-ko-dic data. Morfologik likewise takes a stemmer you provide.

## What moved, and what it used to be called

This is the first release. Packages are `com.oddlyclever.kucene.analysis` and its sub-packages (`...analysis.ja`, `...analysis.ko`, `...analysis.cn.smart`, `...analysis.snowball`, `...analysis.hunspell` and so on), not `org.apache.lucene.analysis`. Lucene's `StandardAnalyzer` is `UnicodeStandardAnalyzer` here. Analyzers return tokens from `tokenize(fieldName, text)` rather than requiring the `TokenStream` `reset`/`incrementToken`/`end`/`close` loop, although Lucene-shaped `TokenStream` and attribute classes also exist for code ported from Lucene.

## What it is not for

It does not index or search. That is `com.oddlyclever.kucene:kucene-core`. It also ships no large dictionaries.
