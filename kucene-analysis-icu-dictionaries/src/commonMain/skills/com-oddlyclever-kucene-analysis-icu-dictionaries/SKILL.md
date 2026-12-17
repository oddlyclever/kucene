---
name: com-oddlyclever-kucene-analysis-icu-dictionaries
description: >-
  ICU's word dictionaries for Thai, Lao, Khmer, Burmese, Chinese and Japanese,
  which kucene-analysis-icu's ICUTokenizer needs to split those scripts into
  words as Lucene's ICUTokenizer does by default. Add it, and call
  ICUWordDictionaries.install() once, when indexing text in those languages;
  leave it out to save about 3 MB when you never see them.
license: Apache-2.0
metadata:
  version: "0.0.1-SNAPSHOT"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene ICU word dictionaries

## What it solves

Thai, Lao, Khmer and Burmese write words without spaces, and Chinese and Japanese without spaces between words. Lucene's `ICUTokenizer` splits them with ICU's word dictionaries. This artifact carries those dictionaries, ICU 77's `thaidict`, `laodict`, `khmerdict`, `burmesedict` and `cjdict`, so `com.oddlyclever:kucene-analysis-icu` tokenizes them exactly as Lucene 10.6 does. It is a separate artifact because the data is about 3 MB, 2 MB of it for Chinese and Japanese.

## How it is meant to be used

```kotlin
ICUWordDictionaries.install()   // once, at startup, before tokenizing
val tokens = ICUTokenizer().tokenize("body", text)
```

## Invariants and traps

**Install before tokenizing.** Without `install()`, `ICUTokenizer` refuses text that needs a dictionary with `UnsupportedOperationException` rather than splitting it differently from Lucene.

**Each dictionary decodes on first use.** The first Chinese or Japanese text costs a one-time decode of the 2 MB dictionary.
