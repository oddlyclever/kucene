---
name: com-oddlyclever-kucene-analysis-icu-translit
description: >-
  ICU's built-in transliteration rules (Traditional-Simplified, Latin-ASCII,
  Han-Latin, Any-Latin, Cyrillic-Latin and about a thousand more) and Unicode
  16 character names, which kucene-analysis-icu's Transliterator and
  ICUTransformFilter need for built-in rule IDs, Any-Name / Name-Any and
  \N{...} escapes, as Lucene's ICUTransformFilter has them. Add it, and call
  ICUTransliterationRules.install() once, when transliterating with built-in
  rules; leave it out to save about 600 KB when you only use custom rules or
  algorithmic transforms.
license: Apache-2.0
metadata:
  version: "0.1.0"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene ICU transliteration rules

## What it solves

Lucene's `ICUTransformFilter` transliterates with ICU's built-in rule sets, such as `Traditional-Simplified` for Chinese search or `Any-Latin; Latin-ASCII` to fold scripts to ASCII. This artifact carries those rule sets, ICU 77.1's 1,007 rule and alias entries, and the Unicode 16.0.0 character names behind `Any-Name`, `Name-Any`, `[:Name=...:]` and `\N{...}`, so `com.oddlyclever.kucene:kucene-analysis-icu` transliterates exactly as Lucene 10.6 does. It is separate because the data is about 600 KB (RAD-0007).

## How it is meant to be used

```kotlin
ICUTransliterationRules.install()   // once, at startup, before creating transliterators
val filter = ICUTransformFilter(Transliterator.getInstance("Traditional-Simplified"))
```

## Invariants and traps

**Install before use.** Without `install()`, built-in rule IDs and character names throw `UnsupportedOperationException` rather than transliterating differently from Lucene.

**Not needed for everything.** Custom rules (`Transliterator.createFromRules`) and algorithmic transforms (`NFC`, `Lower`, `Any-Hex`, `Null`, `Remove`, ...) work with `kucene-analysis-icu` alone.

**Each table decodes on first use.** The first built-in rule or name lookup costs a one-time decode.
