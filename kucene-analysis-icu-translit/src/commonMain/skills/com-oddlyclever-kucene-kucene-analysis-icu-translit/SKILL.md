---
name: com-oddlyclever-kucene-kucene-analysis-icu-translit
description: >-
  Convert text between scripts in Kotlin Multiplatform: romanize Chinese,
  Cyrillic, Greek, Arabic or any other script (Any-Latin, Han-Latin,
  Cyrillic-Latin), turn Traditional Chinese into Simplified, fold accented Latin
  to ASCII (Latin-ASCII), and look up Unicode character names. Use instead of
  hand-written transliteration tables, for example so a search typed in Latin
  letters finds Cyrillic text. This is the data (ICU 77's built-in rules and
  Unicode 16 names, about 600 KB) that Transliterator and ICUTransformFilter in
  com.oddlyclever.kucene:kucene-analysis-icu need for built-in rule IDs,
  Any-Name and \N{...} escapes; ICUTransliterationRules.install() makes it
  available. Custom rules and algorithmic transforms work without it.
license: Apache-2.0
metadata:
  version: "0.1.0"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene ICU transliteration rules

## What it solves

Lucene's `ICUTransformFilter` transliterates with ICU's built-in rule sets, such as `Traditional-Simplified` for Chinese search or `Any-Latin; Latin-ASCII` to fold scripts to ASCII. This artifact carries those rule sets, ICU 77.1's 1,007 rule and alias entries, and the Unicode 16.0.0 character names behind `Any-Name`, `Name-Any`, `[:Name=...:]` and `\N{...}`, so `com.oddlyclever.kucene:kucene-analysis-icu` transliterates exactly as Lucene 10.6 does. It is separate because the data is about 600 KB.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

```kotlin
ICUTransliterationRules.install()   // once, at startup, before creating transliterators
val filter = ICUTransformFilter(Transliterator.getInstance("Traditional-Simplified"))
```

## Invariants and traps

**Install before use.** Without `install()`, built-in rule IDs and character names throw `UnsupportedOperationException` rather than transliterating differently from Lucene.

**Not needed for everything.** Custom rules (`Transliterator.createFromRules`) and algorithmic transforms (`NFC`, `Lower`, `Any-Hex`, `Null`, `Remove`, ...) work with `kucene-analysis-icu` alone.

**Each table decodes on first use.** The first built-in rule or name lookup costs a one-time decode.

## What moved, and what it used to be called

This is the first published release. ICU4J finds its rules on the classpath by itself; here nothing is found until `install()` is called.

## What it is not for

It holds data only. `Transliterator` and `ICUTransformFilter` are in `com.oddlyclever.kucene:kucene-analysis-icu`.
