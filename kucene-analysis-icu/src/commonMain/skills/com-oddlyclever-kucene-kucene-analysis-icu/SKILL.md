---
name: com-oddlyclever-kucene-kucene-analysis-icu
description: >-
  Unicode normalization (NFC, NFD, NFKC, NFKD, NFKC_Casefold,
  NFKC_Simple_Casefold), search folding (Lucene's ICUFoldingFilter, UTR #30:
  case, accents, width, digits), a normalizing char filter with exact offset
  correction, and script-aware tokenization (ICUTokenizer), locale-aware
  collation keys (Collator, ICUCollationKeyAnalyzer), and ICU transliteration
  (Transliterator, ICUTransformFilter, icuTransform) in Kotlin Multiplatform,
  matching Apache Lucene's lucene-analysis-icu output. Use instead of pulling in
  ICU4J, or hand-rolling accent stripping, case folding, or script
  transliteration, when indexing multilingual text or migrating Lucene analyzers
  that use icuNormalizer2, icuFolding, icuTransform, or the icu tokenizer.
license: Apache-2.0
metadata:
  version: "0.1.1"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene ICU analysis

## What it solves

Multilingual search needs text to compare equal however it was typed: `ﬁ` and `fi`, `Ａ` and `a`, `é` composed or as `e` plus an accent, `Straße` and `strasse`-like folds. Apache Lucene® does this with its ICU module (`icuNormalizer2`, `icuFolding`, the `icu` tokenizer), which needs ICU4J on the JVM. This module gives the same results in pure Kotlin on every target, from the same Unicode 16.0.0 data Lucene 10.6 uses.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

```kotlin
// Token filters, as in a Lucene analyzer chain
val folded = ICUFoldingFilter().filter(tokens)          // Lucene's ICUFoldingFilter
val nfkcCf = ICUNormalizer2Filter().filter(tokens)      // ICUNormalizer2Filter, nfkc_cf by default

// From factory arguments, as Lucene's factories take them
val filter = ICUNormalizer2FilterFactory(mapOf("form" to "nfkc", "mode" to "decompose")).create()
val swedish = ICUFoldingFilterFactory(mapOf("filter" to "[^åäöÅÄÖ]")).create()   // fold everything except å ä ö

// Tokenizer with default rules or per-script custom `.rbbi` rulefiles
val loader = ClasspathResourceLoader(resources = mapOf("Latn.rbbi" to customRulesBytes))
val tokenizer = ICUTokenizerFactory(mapOf("rulefiles" to "Latn:Latn.rbbi")).apply { inform(loader) }.create()

// Before tokenizing, keeping offsets pointing into the original text
val filtered = ICUNormalizer2CharFilter().filter(text)
filtered.text                  // normalized text
filtered.correctOffset(5)      // offset 5 in filtered.text, mapped back into text

// Direct normalization
Normalizer2.NFC.normalize("Å")                     // "Å"
Normalizer2.getInstance("nfkc_cf", Normalizer2.Mode.Compose).normalize("ＡＢＣ") // "abc"

// Collation keys, with com.oddlyclever.kucene:kucene-analysis-icu-collation installed
ICUCollationRootData.install()
val collator = Collator.getInstance("sv").also { it.setStrength(Collator.SECONDARY) }
val sortField = ICUCollationDocValuesField("name_sort", collator)   // Lucene's ICUCollationDocValuesField bytes

// Transliteration (`icuTransform`), with com.oddlyclever.kucene:kucene-analysis-icu-translit installed for built-in rules
ICUTransliterationRules.install()
val latin = ICUTransformFilterFactory(mapOf("id" to "Any-Latin; NFD; [:Nonspacing Mark:] Remove")).create().filter(tokens)
val custom = ICUTransformFilter(Transliterator.createFromRules("Custom", "a > b; c { d > e;"))
```

## Invariants and traps

**The data is Unicode 16.0.0, on purpose.** Lucene 10.6 runs on ICU 77, which is Unicode 16, so Kucene matches it exactly. Characters added in Unicode 17 pass through unchanged, as they do in Lucene 10.6.

**`filter` patterns support literal sets and UCD 16.0.0 property expressions.** `[abc]`, ranges, `^`, nested sets with `&` and `-`, `\u`/`\x{}` escapes, and property expressions (`[:Latin:]`, `[:Nonspacing Mark:]`, `[:^Prop=Value:]`, `\p{L}`, `\P{...}`) all work. `{string}` elements in standalone filter patterns throw `IllegalArgumentException`.

**Thai, Lao, Khmer, Burmese, Chinese and Japanese need the dictionaries.** They are in `com.oddlyclever.kucene:kucene-analysis-icu-dictionaries`, whose `ICUWordDictionaries.install()` is called once; without them `ICUTokenizer` refuses those scripts with `UnsupportedOperationException` rather than splitting them differently from Lucene.

**Collation needs its data.** It is in `com.oddlyclever.kucene:kucene-analysis-icu-collation`, whose `ICUCollationRootData.install()` is called once; without it `Collator.getInstance` throws `UnsupportedOperationException`. Keys are byte-identical to ICU4J 77.1. `ICUCollationKeyAnalyzer` indexes the key as lowercase hex, because Kucene's terms are text; hex sorts in the same order as the bytes.

**Custom `.rbbi` `rulefiles` compile in pure Kotlin.** Pass `rulefiles` (`"Latn:path.rbbi,..."`) to `ICUTokenizerFactory` and call `inform(loader)` (or call `RuleBasedBreakIterator.fromRules(rules)` directly); `\N{...}` Unicode name escapes inside `.rbbi` sets require `ICUTransliterationRules.install()` from `com.oddlyclever.kucene:kucene-analysis-icu-translit`.

**Built-in transliteration rules and Unicode names need `com.oddlyclever.kucene:kucene-analysis-icu-translit`.** Algorithmic transforms (`Null`, `Remove`, `NFC`/`NFD`/`NFKC`/`NFKD`/`FCD`/`FCC`, `Lower`/`Upper`/`Title`/`CaseFold`, `Any-Hex*`/`Hex-Any*`, `Any-BreakInternal`) and custom rules (`Transliterator.createFromRules`) work with `kucene-analysis-icu` alone. Built-in rule IDs (`Traditional-Simplified`, `Latin-ASCII`, `Han-Latin`, `Any-Latin`, etc.), `Any-Name`/`Name-Any`, and `[:Name=...:]` / `\N{...}` require `com.oddlyclever.kucene:kucene-analysis-icu-translit` with `ICUTransliterationRules.install()` called once; without it they throw `UnsupportedOperationException`.

**Folding is not stemming.** `icuFolding` lowercases and strips accents; it does not reduce words to stems. Add a stemmer after it.

## What moved, and what it used to be called

This is the first published release. Everything in Lucene 10.6's ICU module is here, under `com.oddlyclever.kucene.analysis.icu` instead of `org.apache.lucene.analysis.icu`, and so are the ICU4J classes it needs (`Normalizer2`, `Collator`, `RuleBasedCollator`, `Transliterator`), instead of `com.ibm.icu`. Filters and tokenizers work on token lists: `filter(tokens)` and `tokenize(fieldName, text)`, not a `TokenStream`.

## What it is not for

It carries no word dictionaries, collation data or built-in transliteration rules; those are the three data artifacts named above.
