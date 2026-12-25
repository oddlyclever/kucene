---
name: com-oddlyclever-kucene-kucene-analysis-icu-dictionaries
description: >-
  Split Thai, Lao, Khmer, Burmese, Chinese and Japanese text into words in
  Kotlin Multiplatform, for languages written without spaces, so that search
  matches whole words. Use instead of hand-rolling a longest-match word
  segmenter for those scripts. This is the data (ICU 77's word dictionaries,
  about 3 MB) that the ICUTokenizer in
  com.oddlyclever.kucene:kucene-analysis-icu needs to split them as Lucene's
  ICUTokenizer does; ICUWordDictionaries.install() makes it available. Without
  it, the tokenizer throws UnsupportedOperationException on those scripts; text
  in other scripts does not need it.
license: Apache-2.0
metadata:
  version: "0.1.1"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene ICU word dictionaries

## What it solves

Thai, Lao, Khmer and Burmese write words without spaces, and Chinese and Japanese without spaces between words. Lucene's `ICUTokenizer` splits them with ICU's word dictionaries. This artifact carries those dictionaries, ICU 77's `thaidict`, `laodict`, `khmerdict`, `burmesedict` and `cjdict`, so `com.oddlyclever.kucene:kucene-analysis-icu` tokenizes them exactly as Lucene 10.6 does. It is a separate artifact because the data is about 3 MB, 2 MB of it for Chinese and Japanese.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

```kotlin
ICUWordDictionaries.install()   // once, at startup, before tokenizing
val tokens = ICUTokenizer().tokenize("body", text)
```

## Invariants and traps

**Install before tokenizing.** Without `install()`, `ICUTokenizer` refuses text that needs a dictionary with `UnsupportedOperationException` rather than splitting it differently from Lucene.

**Each dictionary decodes on first use.** The first Chinese or Japanese text costs a one-time decode of the 2 MB dictionary.

## What moved, and what it used to be called

This is the first published release. ICU4J finds its dictionaries on the classpath by itself; here nothing is found until `install()` is called.

## What it is not for

It holds data only. `ICUTokenizer` is in `com.oddlyclever.kucene:kucene-analysis-icu`.
