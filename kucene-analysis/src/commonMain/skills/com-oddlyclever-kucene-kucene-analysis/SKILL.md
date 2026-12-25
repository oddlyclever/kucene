---
name: com-oddlyclever-kucene-kucene-analysis
description: >-
  Turn text into search terms in Kotlin Multiplatform: tokenize, lowercase,
  remove stop words and stem words for dozens of languages (English, German,
  French, Spanish, Russian, Arabic, Hindi, Chinese, Japanese, Korean, Polish and
  more), so a search for "running" finds "run". Use instead of hand-rolling word
  splitting, stemming or lemmatization, stop-word lists, accent or diacritic
  folding (ASCII folding), synonyms, n-grams and edge n-grams for autocomplete,
  phonetic matching (Soundex, Metaphone, sounds-like search), word
  decompounding, Hunspell dictionaries, HTML stripping or Unicode (UAX#29) word
  boundaries. Ports Apache Lucene®'s analysis modules (common, kuromoji, nori,
  smartcn, stempel, morfologik, phonetic), including Lucene's real
  StandardAnalyzer as UnicodeStandardAnalyzer and CustomAnalyzer pipelines built
  by factory name.
license: Apache-2.0
metadata:
  version: "0.1.1"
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

Other languages follow the same naming: `FrenchAnalyzer`, `GermanAnalyzer` and so on. Each takes its stop words as a parameter, and `getDefaultStopSet()` on its companion returns the defaults to extend. When no language fits, `UnicodeStandardAnalyzer` is Lucene's `StandardAnalyzer` pipeline: the UAX#29 tokenizer, lowercasing, and optional stop words. `WhitespaceAnalyzer`, `KeywordAnalyzer` and `SimpleAnalyzer` are objects, so they are passed without parentheses.

**Use a different analyzer per field** with `PerFieldAnalyzerWrapper(defaultAnalyzer, mapOf("sku" to KeywordAnalyzer))`.

**Compose your own pipeline** with `CustomAnalyzer.builder()`, from instances or by Lucene's factory names:

```kotlin
val analyzer = CustomAnalyzer.builder()
    .withTokenizer("standard")
    .addTokenFilter("lowercase")
    .addTokenFilter("asciiFolding")
    .build()
```

Filters that read a word list or a dictionary need a `ResourceLoader` passed to `builder(loader)`: `ClasspathResourceLoader` with the files' bytes registered on it works on every target. A filter can be applied to some tokens only with `whenTerm { ... }`.

**Synonyms, autocomplete and sounds-like search** are token filters for such a pipeline: `SynonymGraphFilter`, `EdgeNGramTokenFilter`, and the phonetic filters. For autocomplete, use edge n-grams in the index analyzer only, and an analyzer without them for the query.

## Invariants and traps

**Index and query with the same analyzer.** If documents are stemmed with `EnglishAnalyzer` but queries are built from raw words, "running" never matches the indexed "run". The symptom is zero hits for a word that is plainly in the text.

**`StandardAnalyzer` in `com.oddlyclever.kucene:kucene-core` is not Lucene's.** For Lucene-identical tokens, use `UnicodeStandardAnalyzer` from this module.

**Some languages need data you supply.** `JapaneseAnalyzer` and `KoreanAnalyzer` take a tokenizer built from a dictionary, `SmartChineseAnalyzer` takes a word and a bigram dictionary, `PolishAnalyzer` takes a stemmer table, and `UkrainianMorfologikAnalyzer` takes a stemmer. None has a no-argument constructor, because the module does not bundle that data. `CJKAnalyzer` handles Chinese, Japanese and Korean without a dictionary, by indexing pairs of characters.

## What moved, and what it used to be called

This is the first published release. The shape an agent will guess is `org.apache.lucene.analysis`, and Kucene differs from it:

- Packages are `com.oddlyclever.kucene.analysis` and its sub-packages (`...analysis.ja`, `...analysis.ko`, `...analysis.cn.smart`, `...analysis.snowball`, `...analysis.hunspell` and so on).
- Lucene's `StandardAnalyzer` is `UnicodeStandardAnalyzer` here.
- Analyzers return tokens from `tokenize(fieldName, text)` rather than requiring the `TokenStream` `reset`/`incrementToken`/`end`/`close` loop, and filters turn one token list into another. Lucene-shaped `TokenStream` and attribute classes also exist for code ported from Lucene.
- `CustomAnalyzer` factory names are looked up in a built-in table, not through `ServiceLoader`, and the names are Lucene's.

## What it is not for

It does not index or search. That is `com.oddlyclever.kucene:kucene-core`. It also ships no large dictionaries.
